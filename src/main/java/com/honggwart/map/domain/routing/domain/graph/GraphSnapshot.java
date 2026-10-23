package com.honggwart.map.domain.routing.domain.graph;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import com.honggwart.map.domain.node.domain.NodeType;
import com.honggwart.map.domain.place.domain.PlaceMember;
import com.honggwart.map.domain.place.domain.PlaceView;

/**
 * 불변 그래프 스냅샷 — 노드 맵 + 인접 리스트.
 *
 * <p>재빌드는 이 객체를 통째로 새로 만들어 교체하는 방식이다({@link GraphRegistry}). 그래야
 * 재빌드 도중에도 진행 중인 요청이 일관된 그래프를 계속 보게 된다 — 기존 스냅샷을 제자리에서
 * 수정하면 탐색 도중 간선이 사라지는 상황이 생긴다.
 */
public final class GraphSnapshot {

    /** 통행 가능한 노드만. Dijkstra가 보는 세계다. */
    private final Map<Long, GraphNode> traversable;

    /**
     * <b>SYMBOLIC 포함</b> 전체 노드의 메타데이터.
     *
     * <p>SYMBOLIC은 통행 대상이 아니지만 이름은 필요하다 — step의 {@code context.buildingName}이
     * "가장 가까운 SYMBOLIC 조상의 이름"이기 때문이다(ROUTING.md §5). 통행 가능성과 이름 조회를
     * 분리해, 상징 노드가 경로에 끼어들지 않으면서도 건물명은 해석되게 한다.
     */
    private final Map<Long, GraphNode> metadata;

    private final Map<Long, List<EdgeRef>> adjacency;
    private final Map<Long, EdgeRef> edgesById;
    private final Map<UUID, GraphPlace> places;
    private final Map<Long, UUID> nodePlaces;
    private final Map<UUID, Long> buildingAnchors;
    private final boolean placeAware;

    private GraphSnapshot(Map<Long, GraphNode> traversable,
                          Map<Long, GraphNode> metadata,
                          Map<Long, List<EdgeRef>> adjacency,
                          Map<Long, EdgeRef> edgesById,
                          Map<UUID, GraphPlace> places,
                          Map<Long, UUID> nodePlaces,
                          Map<UUID, Long> buildingAnchors,
                          boolean placeAware) {
        this.traversable = traversable;
        this.metadata = metadata;
        this.adjacency = adjacency;
        this.edgesById = edgesById;
        this.places = places;
        this.nodePlaces = nodePlaces;
        this.buildingAnchors = buildingAnchors;
        this.placeAware = placeAware;
    }

    public static GraphSnapshot empty() {
        return of(List.of(), List.of());
    }

    /**
     * 노드·간선 목록으로 스냅샷을 만든다.
     *
     * <p>두 가지를 <b>구조적으로</b> 보장한다.
     * <ul>
     *   <li>{@code SYMBOLIC} 노드는 적재하지 않는다. 적재하면 정문 → 건물 → 후문처럼 상징 노드를
     *       관통하는 0비용 가짜 경로가 생긴다(ROUTING.md §3).</li>
     *   <li>양 끝 중 하나라도 적재되지 않은 간선은 버린다. 위 규칙 때문에 SYMBOLIC에 붙은 간선이
     *       흘러들어와도 여기서 걸러지므로, 관리자 API가 실수로 그런 간선을 만들어도
     *       그래프는 오염되지 않는다.</li>
     * </ul>
     */
    public static GraphSnapshot of(Collection<GraphNode> allNodes, Collection<EdgeRef> allEdges) {
        return build(allNodes, allEdges, List.of(), false);
    }

    public static GraphSnapshot of(Collection<GraphNode> allNodes, Collection<EdgeRef> allEdges,
                                   Collection<PlaceView> allPlaces) {
        return build(allNodes, allEdges, allPlaces, true);
    }

    private static GraphSnapshot build(Collection<GraphNode> allNodes, Collection<EdgeRef> allEdges,
                                       Collection<PlaceView> allPlaces, boolean placeAware) {
        Map<Long, GraphNode> metadata = new HashMap<>();
        Map<Long, GraphNode> traversable = new HashMap<>();
        for (GraphNode node : allNodes) {
            metadata.put(node.id(), node);
            if (node.nodeType() != NodeType.SYMBOLIC) {
                traversable.put(node.id(), node);
            }
        }

        Map<Long, List<EdgeRef>> adjacency = new HashMap<>();
        Map<Long, EdgeRef> edgesById = new HashMap<>();
        for (EdgeRef edge : allEdges) {
            if (!traversable.containsKey(edge.fromNodeId()) || !traversable.containsKey(edge.toNodeId())) {
                continue;
            }
            edgesById.put(edge.edgeId(), edge);
            adjacency.computeIfAbsent(edge.fromNodeId(), key -> new ArrayList<>()).add(edge);
            if (edge.bidirectional()) {
                adjacency.computeIfAbsent(edge.toNodeId(), key -> new ArrayList<>()).add(edge.reversed());
            }
        }

        adjacency.replaceAll((key, edges) -> edges.stream()
                .sorted(Comparator.comparingLong(EdgeRef::toNodeId).thenComparingLong(EdgeRef::edgeId))
                .toList());
        Map<UUID, GraphPlace> places = new HashMap<>();
        Map<Long, UUID> nodePlaces = new HashMap<>();
        Map<UUID, Long> buildingAnchors = new HashMap<>();
        for (PlaceView place : allPlaces) {
            List<Long> access = new ArrayList<>();
            Long primaryAccess = null;
            for (PlaceMember member : place.members()) {
                GraphNode node = metadata.get(member.nodeId());
                if (node == null || nodePlaces.putIfAbsent(member.nodeId(), place.id()) != null) {
                    throw new IllegalStateException("Place membership references a missing or duplicated node");
                }
                if ("BUILDING_ANCHOR".equals(member.role())) {
                    if (!"BUILDING".equals(place.kind()) || node.nodeType() != NodeType.SYMBOLIC
                            || buildingAnchors.putIfAbsent(place.id(), node.id()) != null) {
                        throw new IllegalStateException("Invalid building anchor");
                    }
                } else {
                    String expectedRole = switch (place.kind()) {
                        case "BUILDING" -> "BUILDING_ENTRANCE";
                        case "ROOM" -> "ROOM_DOOR";
                        case "FACILITY" -> "FACILITY_ACCESS";
                        case "POI" -> "POI_ACCESS";
                        default -> throw new IllegalStateException("Unknown place kind");
                    };
                    if (!expectedRole.equals(member.role()) || !traversable.containsKey(node.id())) {
                        throw new IllegalStateException("Invalid place access role");
                    }
                    access.add(node.id());
                    if (member.primary()) {
                        if (primaryAccess != null) throw new IllegalStateException("Multiple primary accesses");
                        primaryAccess = node.id();
                    }
                }
            }
            access.sort(Long::compareTo);
            Long display = primaryAccess != null ? primaryAccess
                    : access.contains(place.legacyNodeId()) ? place.legacyNodeId() : null;
            GraphPlace previous = places.putIfAbsent(place.id(),
                    new GraphPlace(place.id(), place.kind(), place.displayName(), place.status(),
                            place.buildingPlaceId(), place.legacyNodeId(), access, display));
            if (previous != null) throw new IllegalStateException("Duplicate place identity");
        }
        for (GraphPlace place : places.values()) {
            if (place.buildingPlaceId() != null) {
                GraphPlace building = places.get(place.buildingPlaceId());
                if (building == null || !"BUILDING".equals(building.kind())) {
                    throw new IllegalStateException("Invalid parent building identity");
                }
            }
            if (place.legacyNodeId() != null
                    && !place.id().equals(nodePlaces.get(place.legacyNodeId()))) {
                throw new IllegalStateException("Representative node is not a place member");
            }
        }
        return new GraphSnapshot(Map.copyOf(traversable), Map.copyOf(metadata),
                Map.copyOf(adjacency), Map.copyOf(edgesById), Map.copyOf(places),
                Map.copyOf(nodePlaces), Map.copyOf(buildingAnchors), placeAware);
    }

    /** 해당 노드에서 나가는 간선들(진행 방향 반영). 없으면 빈 목록. */
    public List<EdgeRef> neighbors(long nodeId) {
        return adjacency.getOrDefault(nodeId, List.of());
    }

    /** 노드 메타데이터. SYMBOLIC도 조회된다(이름 해석용) — 통행 가능 여부는 {@link #contains}로 본다. */
    public GraphNode node(long nodeId) {
        return metadata.get(nodeId);
    }

    public EdgeRef edge(long edgeId) {
        return edgesById.get(edgeId);
    }

    /** <b>통행 가능한가.</b> SYMBOLIC은 메타데이터로는 조회되지만 여기서는 false다. */
    public boolean contains(long nodeId) {
        return traversable.containsKey(nodeId);
    }

    /**
     * 장소 기능 사용 시 검증된 BUILDING 앵커, 구형 스냅샷은 가장 가까운 SYMBOLIC 조상.
     *
     * <p>미등록 경유점은 부모를 거슬러 올라간다. 장소 기능 사용 시 비건물 SYMBOLIC은 건물로 간주하지 않는다.
     */
    public GraphNode symbolicAncestor(long nodeId) {
        GraphNode current = metadata.get(nodeId);
        // 부모 체인에 순환이 생겨도 무한 루프에 빠지지 않도록 방문 노드를 기록한다.
        Set<Long> visited = new java.util.HashSet<>();
        while (current != null && visited.add(current.id())) {
            if (placeAware) {
                GraphPlace place = placeForNode(current.id());
                if (place != null) {
                    UUID buildingId = "BUILDING".equals(place.kind()) ? place.id() : place.buildingPlaceId();
                    Long anchor = buildingId == null ? null : buildingAnchors.get(buildingId);
                    if (anchor != null) return metadata.get(anchor);
                }
            } else if (current.nodeType() == NodeType.SYMBOLIC) {
                return current;
            }
            Long parentId = current.parentNodeId();
            current = parentId == null ? null : metadata.get(parentId);
        }
        return null;
    }

    public GraphPlace place(UUID id) {
        return places.get(id);
    }

    public GraphPlace placeForNode(long nodeId) {
        UUID placeId = nodePlaces.get(nodeId);
        return placeId == null ? null : places.get(placeId);
    }

    public boolean placeAware() {
        return placeAware;
    }

    public int placeCount() {
        return places.size();
    }

    public Set<Long> nodeIds() {
        return traversable.keySet();
    }

    public int nodeCount() {
        return traversable.size();
    }

    public int edgeCount() {
        return edgesById.size();
    }
}
