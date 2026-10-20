package com.honggwart.map.domain.routing.application;

import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.honggwart.map.global.exception.CustomException;
import com.honggwart.map.global.exception.ErrorCode;
import com.honggwart.map.domain.graph.domain.EdgeType;
import com.honggwart.map.domain.node.domain.Node;
import com.honggwart.map.domain.node.dao.NodeRepository;
import com.honggwart.map.domain.node.domain.NodeType;
import com.honggwart.map.domain.routing.domain.RouteResult;
import com.honggwart.map.domain.routing.domain.EndpointReference;
import com.honggwart.map.domain.routing.domain.RouteQueryResult;
import com.honggwart.map.domain.routing.domain.TravelTimePolicy;
import com.honggwart.map.domain.routing.domain.RoutingMode;
import com.honggwart.map.domain.routing.domain.algorithm.Dijkstra;
import com.honggwart.map.domain.routing.domain.graph.EdgeRef;
import com.honggwart.map.domain.routing.domain.graph.GraphNode;
import com.honggwart.map.domain.routing.domain.graph.GraphSnapshot;
import com.honggwart.map.domain.routing.domain.graph.GraphPlace;
import com.honggwart.map.domain.routing.domain.instruction.ElevatorCongestion;
import com.honggwart.map.domain.routing.domain.instruction.RouteStep;
import com.honggwart.map.domain.routing.domain.instruction.StepExtractor;
import com.honggwart.map.domain.routing.domain.instruction.StepType;

/**
 * 길찾기 진입점 (ROUTING.md §6).
 *
 * <p>한 번의 요청으로 <b>모드별 후보를 여러 개</b> 만들어 반환한다. 노드 조회와 출입 노드 집합
 * 산출은 모드와 무관하므로 요청당 1회만 수행하고, 그 뒤 모드별로 탐색만 반복한다. 그래프는
 * 모드와 무관하게 공유되므로 요청당 그래프 적재는 0회다.
 */
@Service
public class RouteService {

    private final GraphRegistry graphRegistry;
    private final NodeRepository nodeRepository;
    private final boolean placesEnabled;
    private final Clock clock;

    public RouteService(GraphRegistry graphRegistry, NodeRepository nodeRepository) {
        this(graphRegistry, nodeRepository, false);
    }

    public RouteService(GraphRegistry graphRegistry, NodeRepository nodeRepository,
                        boolean placesEnabled) {
        this(graphRegistry, nodeRepository, placesEnabled, Clock.systemUTC());
    }

    public RouteService(GraphRegistry graphRegistry, NodeRepository nodeRepository, Clock clock) {
        this(graphRegistry, nodeRepository, false, clock);
    }

    @Autowired
    public RouteService(GraphRegistry graphRegistry, NodeRepository nodeRepository,
                        @Value("${app.places.enabled:false}") boolean placesEnabled, Clock clock) {
        this.graphRegistry = graphRegistry;
        this.nodeRepository = nodeRepository;
        this.placesEnabled = placesEnabled;
        this.clock = clock;
    }

    /**
     * @param modes 비어 있으면 전체 모드를 계산한다. 반환 순서는 항상 {@link RoutingMode} 선언
     *              순서이며, 요청한 집합의 순서에 좌우되지 않는다(API.md §2 "순서 고정").
     * @return 성립한 후보만 담긴 목록. 전 모드 실패면 빈 목록이며 호출부가 404로 매핑한다.
     * @throws CustomException 존재하지 않는 nodeId ({@link ErrorCode#NODE_NOT_FOUND})
     */
    @Transactional(readOnly = true)
    public List<RouteResult> route(long fromNodeId, long toNodeId, Set<RoutingMode> modes) {
        Instant departure = clock.instant();
        if (placesEnabled) {
            RouteQueryResult result = route(EndpointReference.node(fromNodeId), EndpointReference.node(toNodeId),
                    modes, departure);
            return result instanceof RouteQueryResult.RoutesFound found ? found.routes() : List.of();
        }
        return routeLegacy(fromNodeId, toNodeId, modes, departure);
    }

    private List<RouteResult> routeLegacy(long fromNodeId, long toNodeId, Set<RoutingMode> modes,
                                          Instant departure) {
        // [모드 무관 — 1회만 수행]
        Endpoints from = resolveEndpoints(fromNodeId);
        Endpoints to = resolveEndpoints(toNodeId);

        GraphSnapshot graph = graphRegistry.snapshot();
        return search(graph, from, to, modes, departure);
    }

    /** Both identity resolution and graph traversal use one captured snapshot. */
    public RouteQueryResult route(EndpointReference fromReference, EndpointReference toReference,
                                  Set<RoutingMode> modes) {
        return route(fromReference, toReference, modes, clock.instant());
    }

    private RouteQueryResult route(EndpointReference fromReference, EndpointReference toReference,
                                   Set<RoutingMode> modes, Instant departure) {
        if (!placesEnabled) {
            if (fromReference.placeId() != null || toReference.placeId() != null) {
                throw new CustomException(ErrorCode.INVALID_PARAMETER, "장소 기반 길찾기가 아직 활성화되지 않았습니다.");
            }
            return routesFound(routeLegacy(fromReference.nodeId(), toReference.nodeId(), modes, departure));
        }
        GraphSnapshot graph = graphRegistry.snapshot();
        if (!graph.placeAware()) throw new IllegalStateException("Place routing snapshot has not been loaded");
        ResolvedIdentity from = resolveIdentity(graph, fromReference);
        ResolvedIdentity to = resolveIdentity(graph, toReference);
        if (from.identity().equals(to.identity())) return new RouteQueryResult.SamePlace();
        return routesFound(search(graph, accessPoints(graph, from), accessPoints(graph, to), modes, departure));
    }

    private RouteQueryResult.RoutesFound routesFound(List<RouteResult> results) {
        if (results.isEmpty()) throw new CustomException(ErrorCode.ROUTE_NOT_FOUND);
        return new RouteQueryResult.RoutesFound(results);
    }

    private ResolvedIdentity resolveIdentity(GraphSnapshot graph, EndpointReference reference) {
        GraphPlace place;
        GraphNode requested = null;
        if (reference.nodeId() != null) {
            requested = graph.node(reference.nodeId());
            if (requested == null) throw new CustomException(ErrorCode.NODE_NOT_FOUND);
            place = graph.placeForNode(reference.nodeId());
        } else {
            place = graph.place(reference.placeId());
            if (place == null) throw new CustomException(ErrorCode.PLACE_NOT_FOUND);
        }
        if (place != null && !"ACTIVE".equals(place.status())) {
            throw new CustomException(ErrorCode.PLACE_INACTIVE);
        }
        Object identity = place == null ? reference.nodeId() : place.id();
        return new ResolvedIdentity(reference.nodeId(), requested, place, identity);
    }

    private Endpoints accessPoints(GraphSnapshot graph, ResolvedIdentity endpoint) {
        GraphPlace place = endpoint.place();
        if (place == null) {
            GraphNode node = endpoint.requested();
            List<Long> access = graph.contains(node.id()) ? List.of(node.id()) : List.of();
            return new Endpoints(endpoint.nodeId(), null, access, false, label(node), node.lat(), node.lng());
        }
        // A place's fixed display point is independent of the best entrance selected by each mode.
        GraphNode display = endpoint.requested();
        if (display == null || display.nodeType() == NodeType.SYMBOLIC) {
            display = place.displayNodeId() == null ? null : graph.node(place.displayNodeId());
        }
        return new Endpoints(endpoint.nodeId(), place.id(), place.accessNodeIds(),
                place.accessNodeIds().size() > 1, place.displayName(),
                display == null ? null : display.lat(), display == null ? null : display.lng());
    }

    private List<RouteResult> search(GraphSnapshot graph, Endpoints from, Endpoints to, Set<RoutingMode> modes,
                                     Instant departure) {
        List<RouteResult> results = new ArrayList<>();

        // [모드별 반복] 선언 순서를 그대로 돌아 순서 고정을 보장한다.
        for (RoutingMode mode : RoutingMode.values()) {
            if (modes != null && !modes.isEmpty() && !modes.contains(mode)) {
                continue;
            }
            Optional<Dijkstra.Result> found =
                    Dijkstra.search(graph, from.candidates(), to.candidates(), mode);
            // 이 모드에서 경로가 없으면 결과에서 빠질 뿐, 다른 모드는 계속 계산한다.
            found.ifPresent(result -> results.add(assemble(graph, mode, result, from, to, departure)));
        }
        return List.copyOf(results);
    }

    /**
     * 출발/도착 노드 집합 산출 (ROUTING.md §4).
     *
     * <p>SYMBOLIC이면 자손 ENTRANCE 전체, 아니면 자기 자신 하나. ENTRANCE 자손이 하나도 없으면
     * SYMBOLIC이 아닌 자손 전체로 폴백한다. 집합이 비면 경로 없음으로 이어진다
     * (간선이 없는 교외 상점이 여기 해당).
     */
    private Endpoints resolveEndpoints(long nodeId) {
        Node node = nodeRepository.findById(nodeId)
                .orElseThrow(() -> new CustomException(
                        ErrorCode.NODE_NOT_FOUND, "노드를 찾을 수 없습니다: " + nodeId));

        if (node.getNodeType() != NodeType.SYMBOLIC) {
            return legacyEndpoints(nodeId, List.of(nodeId), false);
        }

        List<Long> entrances = nodeRepository.findEntranceDescendants(nodeId).stream()
                .map(Node::getId)
                .toList();
        boolean multiEntrance = entrances.size() >= 2;
        if (!entrances.isEmpty()) {
            return legacyEndpoints(nodeId, entrances, multiEntrance);
        }

        List<Long> fallback = nodeRepository.findNonSymbolicDescendants(nodeId).stream()
                .map(Node::getId)
                .toList();
        return legacyEndpoints(nodeId, fallback, false);
    }

    private Endpoints legacyEndpoints(long nodeId, List<Long> candidates, boolean multiEntrance) {
        return new Endpoints(nodeId, null, candidates, multiEntrance, null, null, null);
    }

    private RouteResult assemble(GraphSnapshot graph, RoutingMode mode,
                                 Dijkstra.Result result, Endpoints from, Endpoints to, Instant departure) {
        List<Long> nodePath = result.nodePath();
        List<Long> edgePath = result.edgePath();

        List<Boolean> indoorFlags = StepExtractor.polylineIndoorFlags(graph, nodePath.size(), edgePath);
        List<RouteResult.PolylinePoint> polyline = new ArrayList<>(nodePath.size());
        for (int i = 0; i < nodePath.size(); i++) {
            GraphNode node = graph.node(nodePath.get(i));
            polyline.add(new RouteResult.PolylinePoint(
                    node.lat(), node.lng(), node.floor(), node.floorOrder(), indoorFlags.get(i)));
        }

        ElevatorCongestion.Assessment congestion = ElevatorCongestion.assess(graph, nodePath, edgePath, departure);
        List<RouteStep> steps = congestion.mark(StepExtractor.extract(graph, nodePath, edgePath));
        List<EdgeRef> edges = edgePath.stream().map(graph::edge).toList();

        return new RouteResult(
                mode,
                summarize(edges, steps, polyline,
                        TravelTimePolicy.seconds(graph, nodePath, edgePath, 0, edgePath.size()),
                        congestion.anyCongested()),
                endpoint(graph, from, result.usedSource()),
                endpoint(graph, to, result.usedTarget()),
                List.copyOf(polyline),
                steps);
    }

    private RouteResult.Summary summarize(List<EdgeRef> edges, List<RouteStep> steps,
                                          List<RouteResult.PolylinePoint> polyline, double durationSeconds,
                                          boolean elevatorCongested) {
        // 엘리베이터 비용은 보행 거리에서 제외하되 예상 시간에는 유지한다. 모드 배수는 탐색에만 쓴다.
        double distance = edges.stream().mapToDouble(EdgeRef::walkingDistanceMeters).sum();
        double indoorDistance = edges.stream().filter(EdgeRef::indoor)
                .mapToDouble(EdgeRef::walkingDistanceMeters).sum();
        int indoorPercent = distance == 0 ? 0 : (int) Math.round(indoorDistance / distance * 100);
        int floorChanges = (int) steps.stream()
                .filter(step -> step.type() == StepType.FLOOR_CHANGE)
                .count();

        return new RouteResult.Summary(
                distance,
                Math.round(durationSeconds),
                floorChanges,
                indoorPercent,
                elevatorCongested,
                bound(polyline),
                features(edges));
    }

    private RouteResult.Bound bound(List<RouteResult.PolylinePoint> polyline) {
        double minLat = Double.MAX_VALUE;
        double minLng = Double.MAX_VALUE;
        double maxLat = -Double.MAX_VALUE;
        double maxLng = -Double.MAX_VALUE;
        for (RouteResult.PolylinePoint point : polyline) {
            minLat = Math.min(minLat, point.lat());
            minLng = Math.min(minLng, point.lng());
            maxLat = Math.max(maxLat, point.lat());
            maxLng = Math.max(maxLng, point.lng());
        }
        return new RouteResult.Bound(minLat, minLng, maxLat, maxLng);
    }

    private RouteResult.Features features(List<EdgeRef> edges) {
        int stairs = 0;
        int elevators = 0;
        int doors = 0;
        int crosswalks = 0;
        for (EdgeRef edge : edges) {
            if (edge.edgeType() == EdgeType.STAIR) {
                stairs++;
            } else if (edge.edgeType() == EdgeType.ELEVATOR) {
                elevators++;
            } else if (edge.edgeType() == EdgeType.DOOR) {
                doors++;
            }
            if (Boolean.TRUE.equals(edge.properties().get("crosswalk"))) {
                crosswalks++;
            }
        }
        return new RouteResult.Features(stairs, elevators, doors, crosswalks);
    }

    private RouteResult.Endpoint endpoint(GraphSnapshot graph, Endpoints endpoints, long usedNodeId) {
        GraphNode used = graph.node(usedNodeId);
        if (placesEnabled) {
            String entranceName = endpoints.placeId() != null || used.nodeType() == NodeType.ENTRANCE
                    ? label(used) : null;
            return new RouteResult.Endpoint(endpoints.nodeId(), endpoints.placeId(), endpoints.name(),
                    endpoints.lat(), endpoints.lng(), usedNodeId, entranceName, endpoints.multiEntrance());
        }
        // 출입구가 아니면 entranceName은 null이다(API.md §2).
        String entranceName = used != null && used.nodeType() == NodeType.ENTRANCE ? used.name() : null;

        // 표시명·좌표는 usedNodeId가 아니라 검색 노드 기준이다(API.md §2). SYMBOLIC 건물은 통행
        // 대상이 아니지만 metadata 맵에는 있으므로 graph.node로 조회된다. 스냅샷이 DB보다 뒤처져
        // 검색 노드를 못 찾으면 실제 경로 끝점으로 대체한다.
        GraphNode searched = graph.node(endpoints.nodeId());
        if (searched == null) {
            searched = used;
        }
        return new RouteResult.Endpoint(
                endpoints.nodeId(),
                null,
                searched == null ? null : label(searched),
                searched == null ? 0.0 : searched.lat(),
                searched == null ? 0.0 : searched.lng(),
                usedNodeId, entranceName, endpoints.multiEntrance());
    }

    /** 표시명은 {@code display_name} 우선, 없으면 {@code name} — 안내 문구와 같은 폴백이다. */
    private static String label(GraphNode node) {
        return node.displayName() != null ? node.displayName() : node.name();
    }

    /** Place identity is resolved before any candidate collection or graph search. */
    private record ResolvedIdentity(Long nodeId, GraphNode requested, GraphPlace place, Object identity) {}

    private record Endpoints(Long nodeId, UUID placeId, List<Long> candidates, boolean multiEntrance,
                             String name, Double lat, Double lng) {
    }
}
