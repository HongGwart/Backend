package com.honggwart.map.domain.routing.domain.instruction;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import com.honggwart.map.domain.graph.domain.EdgeType;
import com.honggwart.map.domain.node.domain.NodeType;
import com.honggwart.map.domain.routing.domain.graph.EdgeRef;
import com.honggwart.map.domain.routing.domain.graph.GraphNode;
import com.honggwart.map.domain.routing.domain.graph.GraphSnapshot;

/**
 * 노드열 + 간선열 → 사용자 step 목록 (ROUTING.md §5).
 *
 * <h2>실내/실외는 간선이 정한다</h2>
 * 노드에는 indoor 정보가 없으므로, 구간의 실내 여부는 {@code edgePath[i].is_indoor}이고
 * 노드에서의 전환은 <b>진입 간선과 진출 간선의 비교</b>로 판정한다. 건물과 공용 실내 통로의
 * 경계에서도 ENTER/EXIT를 만들지만 indoor는 바꾸지 않는다. 출입문처럼 경계에 놓인
 * 노드 자체로 실내·실외를 단정하지 않는다.
 *
 * <h2>step은 경로를 빈틈없이 분할한다</h2>
 * 각 step의 {@code polylineRange}는 자기 이벤트 지점에서 <b>다음 이벤트 지점까지</b>이며,
 * 인접한 step끼리 끝 인덱스를 공유한다. 그래야 step들의 {@code distanceMeters} 합이 전체 거리와
 * 같아진다. ROUTING.md 검증 항목 "직선 경로(3개 노드, 회전 없음) → step 2개"가 성립하려면
 * DEPART가 도착 직전까지의 거리를 안고 있어야 하므로, 이 분할 방식이 요구된다.
 * (API.md §2 예시의 DEPART는 {@code [0,0]}으로 그려져 있으나, 그 표기를 따르면 첫 구간의 거리가
 * 어느 step에도 속하지 않아 합이 맞지 않는다. 문서의 계산 규칙 쪽을 따랐다.)
 *
 * <h2>FLOOR_CHANGE는 층 변화가 아니라 이동 수단으로 판정한다</h2>
 * 실외(0)와 지상 출입구(1)는 floor가 다르므로 "인접 노드의 floor 변화"를 그대로 쓰면 건물에
 * 드나들 때마다 가짜 층 이동이 생긴다. ROUTING.md §5가 {@code transport}를 간선의
 * {@code edge_type}에서 도출하라고 정한 이상 STAIR/ELEVATOR가 아닌 간선에서는 애초에 이 step을
 * 채울 수 없으므로, <b>수직 이동 간선일 때만</b> 생성한다(V2__seed.sql §0-2).
 */
public final class StepExtractor {

    /** 이하는 직진으로 간주 — 지시를 만들지 않는다. */
    private static final double STRAIGHT_EPSILON_DEGREES = 20.0;

    /** 이상이면 회전 step을 만든다. */
    private static final double TURN_THRESHOLD_DEGREES = 45.0;

    /** 평균 보행 속도 (API.md §2 — 거리/1.2 m/s). */
    private static final double WALKING_SPEED_MPS = 1.2;

    private StepExtractor() {
    }

    public static List<RouteStep> extract(GraphSnapshot graph, List<Long> nodePath, List<Long> edgePath) {
        int nodeCount = nodePath.size();
        if (nodeCount == 0) {
            return List.of();
        }
        if (nodeCount == 1) {
            // 출발지 = 목적지. 안내할 이동이 없다.
            List<Event> only = List.of(new Event(0, StepType.DEPART, null), new Event(0, StepType.ARRIVE, null));
            return buildSteps(graph, nodePath, edgePath, List.of(), only);
        }

        List<EdgeRef> edges = edgePath.stream().map(graph::edge).toList();
        List<Segment> segments = segments(graph, nodePath, edges);
        List<Event> events = new ArrayList<>();
        events.add(new Event(0, StepType.DEPART, null));
        events.addAll(transitionAndTurnEvents(graph, nodePath, segments));
        events.add(new Event(nodeCount - 1, StepType.ARRIVE, null));
        events.addAll(floorChangeEvents(segments, events));

        events.sort(Comparator.comparingInt(Event::index).thenComparingInt(event -> eventPriority(event.type())));
        return buildSteps(graph, nodePath, edgePath, segments, events);
    }

    private static int eventPriority(StepType type) {
        return switch (type) {
            case DEPART -> 0;
            case EXIT_BUILDING -> 1;
            case ENTER_BUILDING -> 2;
            case FLOOR_CHANGE -> 3;
            case WALK, TURN_LEFT, TURN_RIGHT -> 4;
            case ARRIVE -> 5;
        };
    }

    /** 진행 방향의 두 끝점으로 해석한다. edgesById에는 항상 저장된 정방향 간선이 있다. */
    private static List<Segment> segments(GraphSnapshot graph, List<Long> nodePath, List<EdgeRef> edges) {
        List<Segment> segments = new ArrayList<>(edges.size());
        for (int i = 0; i < edges.size(); i++) {
            GraphNode from = graph.node(nodePath.get(i));
            GraphNode to = graph.node(nodePath.get(i + 1));
            GraphNode fromBuilding = graph.symbolicAncestor(from.id());
            GraphNode toBuilding = graph.symbolicAncestor(to.id());
            EdgeRef edge = edges.get(i);
            boolean shared = edge.sharedScope() || from.sharedLayerId() != null || to.sharedLayerId() != null
                    || !Objects.equals(buildingId(fromBuilding), buildingId(toBuilding));
            segments.add(new Segment(edge, from, to, shared ? null : fromBuilding, shared));
        }
        return List.copyOf(segments);
    }

    private static Long buildingId(GraphNode building) {
        return building == null ? null : building.id();
    }

    /**
     * {@code polyline[i].indoor} 산출 (ROUTING.md §5).
     *
     * <p>각 점은 <b>자신에서 출발하는 간선</b>의 실내 여부를 싣는다. 마지막 점은 나가는 간선이
     * 없으므로 직전 값을 복사한다. 이러면 클라이언트가 점 i와 i+1 사이 선분을 그릴 때
     * {@code polyline[i].indoor}를 그대로 스타일로 쓸 수 있다.
     */
    public static List<Boolean> polylineIndoorFlags(GraphSnapshot graph, int nodeCount, List<Long> edgePath) {
        if (nodeCount == 0) {
            return List.of();
        }
        if (edgePath.isEmpty()) {
            return List.of(false);
        }
        List<Boolean> flags = new ArrayList<>(nodeCount);
        for (Long edgeId : edgePath) {
            flags.add(graph.edge(edgeId).indoor());
        }
        flags.add(flags.getLast());
        return List.copyOf(flags);
    }

    /**
     * 연속한 같은 수단의 수직 이동을 하나로 묶는다.
     *
     * <p>1층에서 5층까지 계단으로 올라갈 때 간선은 여러 개지만 안내는 "5층까지 계단으로"
     * 하나여야 한다. 간선마다 step을 만들면 "2층까지", "3층까지"가 줄줄이 나온다.
     * 수단·건물·실내 여부·진행 방향이 바뀌면 묶지 않는다. 같은 건물의 엘리베이터는
     * 층별 소유 레이어가 달라도 한 번의 탑승으로 묶고, 그 밖에는 소유 레이어도 비교한다.
     * 엘리베이터 하차 후에는 보행 이벤트를 추가해 수직 이동의 범위를 하차 지점에서 끝낸다.
     */
    private static List<Event> floorChangeEvents(List<Segment> segments, List<Event> boundaryEvents) {
        List<Event> events = new ArrayList<>();
        int index = 0;
        while (index < segments.size()) {
            Segment first = segments.get(index);
            EdgeRef edge = first.edge();
            if (!edge.isVerticalTransport()) {
                index++;
                continue;
            }
            int runEnd = index;
            while (runEnd + 1 < segments.size()
                    && sameTransportRun(segments.get(runEnd), segments.get(runEnd + 1))) {
                runEnd++;
            }
            GraphNode from = first.from();
            GraphNode to = segments.get(runEnd).to();
            RouteStep.FloorChangeMeta meta = null;
            if (first.shared() || from.floor() == null || to.floor() == null) {
                // 공용 계단에는 건물 층 번호나 통일된 높이 기준이 없다. 0층/상하 방향을 꾸미지 않는다.
                meta = new RouteStep.FloorChangeMeta(null, null, 0, 0, edge.edgeType());
            } else if (!from.floor().equals(to.floor())) {
                meta = new RouteStep.FloorChangeMeta(from.floor(), to.floor(),
                        from.floorOrder(), to.floorOrder(), edge.edgeType());
            }
            if (meta != null) {
                events.add(new Event(index, StepType.FLOOR_CHANGE, meta));
                int landing = runEnd + 1;
                if (edge.edgeType() == EdgeType.ELEVATOR && landing < segments.size()
                        && !segments.get(landing).edge().isVerticalTransport()
                        && boundaryEvents.stream().noneMatch(event -> event.index() == landing)) {
                    // 출입·회전·도착이 이미 경계를 나누면 그 안내를 사용하고 0거리 WALK를 만들지 않는다.
                    events.add(new Event(landing, StepType.WALK, null));
                }
            }
            index = runEnd + 1;
        }
        return events;
    }

    private static boolean sameTransportRun(Segment left, Segment right) {
        return right.edge().isVerticalTransport()
                && left.edge().edgeType() == right.edge().edgeType()
                && left.edge().indoor() == right.edge().indoor()
                && (Objects.equals(left.edge().ownerLayerId(), right.edge().ownerLayerId())
                    || left.edge().edgeType() == EdgeType.ELEVATOR && !left.shared() && left.building() != null)
                && left.shared() == right.shared()
                && Objects.equals(buildingId(left.building()), buildingId(right.building()))
                && left.direction() == right.direction();
    }

    private static List<Event> transitionAndTurnEvents(GraphSnapshot graph, List<Long> nodePath,
                                                       List<Segment> segments) {
        List<Event> events = new ArrayList<>();
        for (int i = 1; i <= nodePath.size() - 2; i++) {
            Segment before = segments.get(i - 1);
            Segment after = segments.get(i);
            EdgeRef incoming = before.edge();
            EdgeRef outgoing = after.edge();

            if (!Objects.equals(before.visibleBuildingId(), after.visibleBuildingId())) {
                if (before.visibleBuildingId() != null) {
                    events.add(new Event(i, StepType.EXIT_BUILDING, null));
                }
                if (after.visibleBuildingId() != null) {
                    events.add(new Event(i, StepType.ENTER_BUILDING, null));
                }
                continue;
            }

            if (!incoming.indoor() && outgoing.indoor()) {
                events.add(new Event(i, StepType.ENTER_BUILDING, null));
                continue;
            }
            if (incoming.indoor() && !outgoing.indoor()) {
                events.add(new Event(i, StepType.EXIT_BUILDING, null));
                continue;
            }
            // 실내 회전 무시: 진입·진출 중 하나라도 실내면 회전 지시를 만들지 않는다.
            // 경계 노드도 여기 걸리지 않는데, 그 지점은 이미 ENTER/EXIT로 안내되므로
            // 회전을 겹쳐 줄 필요가 없다.
            if (incoming.indoor() || outgoing.indoor()) {
                continue;
            }
            double delta = BearingCalculator.turnDelta(
                    graph.node(nodePath.get(i - 1)),
                    graph.node(nodePath.get(i)),
                    graph.node(nodePath.get(i + 1)));
            if (delta >= TURN_THRESHOLD_DEGREES) {
                events.add(new Event(i, StepType.TURN_RIGHT, null));
            } else if (delta <= -TURN_THRESHOLD_DEGREES) {
                events.add(new Event(i, StepType.TURN_LEFT, null));
            }
            // ε < |Δ| < τ 는 직진으로 흡수된다(완만한 곡선이 step을 만들지 않는 이유).
        }
        return events;
    }

    private static List<RouteStep> buildSteps(GraphSnapshot graph, List<Long> nodePath,
                                              List<Long> edgePath, List<Segment> segments, List<Event> events) {
        List<RouteStep> steps = new ArrayList<>(events.size());
        for (int k = 0; k < events.size(); k++) {
            Event event = events.get(k);
            int start = event.index();
            int end = (k + 1 < events.size()) ? events.get(k + 1).index() : nodePath.size() - 1;

            double distance = 0;
            for (int e = start; e < end; e++) {
                distance += graph.edge(edgePath.get(e)).weight();
            }
            EdgeRef representative = representativeEdge(graph, edgePath, start);
            GraphNode startNode = graph.node(nodePath.get(start));
            steps.add(new RouteStep(
                    event.type(),
                    InstructionWriter.write(graph, event, nodePath, segments),
                    startNode.lat(),
                    startNode.lng(),
                    bearing(graph, nodePath, edgePath, start),
                    distance,
                    Math.round(distance / WALKING_SPEED_MPS),
                    new RouteStep.PolylineRange(start, end),
                    context(graph, nodePath.get(start), segments, event),
                    event.meta(),
                    road(representative),
                    landmark(graph, nodePath, start, end)));
        }
        return List.copyOf(steps);
    }

    /**
     * step 첫 구간의 진행 방위 (API.md §2).
     *
     * <p>마지막 step(ARRIVE)은 덮는 구간이 없으므로 <b>직전 구간의 방위를 복사</b>한다 — 도착 화면의
     * 화살표는 마지막으로 진행하던 방향을 가리켜야 한다. 인덱스 클램프는 {@link #representativeEdge}와
     * 같은 관례다.
     *
     * <p>방위는 반드시 {@code nodePath}의 연속한 두 노드로 계산한다. {@link EdgeRef}의
     * {@code fromNodeId}/{@code toNodeId}를 쓰면 안 되는데, 양방향 간선의 뒤집힌 사본은 인접
     * 리스트에만 있고 {@code edgesById}는 정방향 원본을 보관하므로 간선이 가리키는 방향이 실제
     * 진행 방향과 반대일 수 있기 때문이다(GraphSnapshot §of).
     *
     * @return 수직 이동 구간이거나 출발지 = 목적지면 null. 그 외에는 [0, 360)을 소수점 1자리로
     *         반올림한 값 — 부동소수 잡음이 API 계약에 새지 않게 한다.
     */
    private static Double bearing(GraphSnapshot graph, List<Long> nodePath,
                                  List<Long> edgePath, int startIndex) {
        if (nodePath.size() < 2) {
            return null;
        }
        int index = Math.min(startIndex, nodePath.size() - 2);
        if (graph.edge(edgePath.get(index)).isVerticalTransport()) {
            return null;
        }
        double degrees = BearingCalculator.bearing(
                graph.node(nodePath.get(index)), graph.node(nodePath.get(index + 1)));
        return Math.round(degrees * 10) / 10.0;
    }

    /**
     * step의 성격을 대표하는 간선 — 그 step이 덮는 <b>첫 간선</b>이다.
     *
     * <p>마지막 step(ARRIVE)은 덮는 간선이 없으므로 직전 간선을 쓴다. 그래야 도착 지점의
     * 실내 여부가 "마지막으로 지나온 구간"과 일치한다.
     */
    private static EdgeRef representativeEdge(GraphSnapshot graph, List<Long> edgePath, int startIndex) {
        if (edgePath.isEmpty()) {
            return null;
        }
        int edgeIndex = Math.min(startIndex, edgePath.size() - 1);
        return graph.edge(edgePath.get(edgeIndex));
    }

    private static RouteStep.StepContext context(GraphSnapshot graph, long nodeId,
                                                 List<Segment> segments, Event event) {
        Segment segment = segments.isEmpty() ? null : segments.get(Math.min(event.index(), segments.size() - 1));
        boolean indoor = segment != null && segment.edge().indoor();
        if (segment != null && segment.shared()) {
            return new RouteStep.StepContext(indoor, null, null, null, 0);
        }
        String floor = event.type() == StepType.FLOOR_CHANGE && event.meta() != null
                // FLOOR_CHANGE의 context.floor는 도착 층이다(API.md §2).
                ? event.meta().toFloor()
                : graph.node(nodeId).floor();
        int floorOrder = event.type() == StepType.FLOOR_CHANGE && event.meta() != null
                ? event.meta().toFloorOrder() : graph.node(nodeId).floorOrder();

        if (!indoor) {
            // 실외면 건물 필드는 null이다(ROUTING.md §5).
            return new RouteStep.StepContext(false, null, null, floor, floorOrder);
        }
        GraphNode building = segment == null ? null : segment.building();
        return new RouteStep.StepContext(true,
                building == null ? null : building.id(),
                building == null ? null : building.name(),
                floor, floorOrder);
    }

    /** 실외면 도로명, 실내면 복도명 (API.md §2). 없으면 null. */
    private static String road(EdgeRef edge) {
        if (edge == null) {
            return null;
        }
        Object value = edge.properties().get(edge.indoor() ? "corridorName" : "roadName");
        return value == null ? null : value.toString();
    }

    /**
     * step 구간에서 참조할 랜드마크. 구간 내 노드 자신 또는 <b>인접 POI</b>에서 파생한다(ROUTING.md §5).
     *
     * <p>랜드마크는 대개 경로 위가 아니라 경로 <i>옆</i>에 있어서(가게·학원 등 막다른 POI),
     * 경로 노드만 훑으면 거의 항상 null이 된다. 그래서 이웃까지 한 단계 살핀다.
     */
    private static RouteStep.Landmark landmark(GraphSnapshot graph, List<Long> nodePath, int start, int end) {
        for (int i = start; i <= end && i < nodePath.size(); i++) {
            long nodeId = nodePath.get(i);
            RouteStep.Landmark self = toLandmark(graph.node(nodeId));
            if (self != null) {
                return self;
            }
            for (EdgeRef neighbor : graph.neighbors(nodeId)) {
                RouteStep.Landmark adjacent = toLandmark(graph.node(neighbor.toNodeId()));
                if (adjacent != null) {
                    return adjacent;
                }
            }
        }
        return null;
    }

    private static RouteStep.Landmark toLandmark(GraphNode node) {
        if (node == null || node.nodeType() != NodeType.POI) {
            return null;
        }
        Map<String, Object> properties = node.properties();
        if (!Boolean.TRUE.equals(properties.get("landmark"))) {
            return null;
        }
        return new RouteStep.Landmark(node.id(), node.name(), node.lat(), node.lng());
    }

    /** 안내 문구 생성. */
    private static final class InstructionWriter {

        private InstructionWriter() {
        }

        static String write(GraphSnapshot graph, Event event, List<Long> nodePath, List<Segment> segments) {
            GraphNode node = graph.node(nodePath.get(event.index()));
            return switch (event.type()) {
                case DEPART -> depart(graph, node);
                case ARRIVE -> arrive(graph, nodePath);
                case ENTER_BUILDING -> enterBuilding(segments.get(event.index()));
                case EXIT_BUILDING -> exitBuilding(segments.get(event.index() - 1), segments.get(event.index()));
                case FLOOR_CHANGE -> floorChange(event.meta());
                case WALK -> "엘리베이터에서 내려 이동하세요";
                case TURN_LEFT -> "좌회전 후 직진하세요";
                case TURN_RIGHT -> "우회전 후 직진하세요";
            };
        }

        private static String depart(GraphSnapshot graph, GraphNode node) {
            String label = qualifiedName(graph, node);
            return label == null ? "출발합니다" : label + "에서 출발합니다";
        }

        private static String arrive(GraphSnapshot graph, List<Long> nodePath) {
            GraphNode node = graph.node(nodePath.getLast());
            String label = qualifiedName(graph, node);
            return label == null ? "목적지에 도착했습니다" : label + "에 도착했습니다";
        }

        private static String enterBuilding(Segment segment) {
            GraphNode building = segment.building();
            if (segment.shared()) {
                return "실내 공용 통로로 이동하세요";
            }
            return building == null || building.name() == null
                    ? "건물 안으로 들어가세요"
                    : building.name() + " 안으로 들어가세요";
        }

        private static String exitBuilding(Segment before, Segment after) {
            if (after.edge().indoor()) {
                String name = before.building() == null ? null : before.building().name();
                return name == null ? "공용 통로로 이동하세요" : name + "에서 공용 통로로 이동하세요";
            }
            return before.shared() ? "실외 경로로 이동하세요" : "건물 밖으로 나가세요";
        }

        private static String floorChange(RouteStep.FloorChangeMeta meta) {
            if (meta.fromFloor() == null || meta.toFloor() == null
                    || meta.fromFloorOrder() == meta.toFloorOrder()) {
                return meta.transport() == EdgeType.ELEVATOR ? "엘리베이터를 이용하세요" : "계단을 이용하세요";
            }
            // 조사를 붙여 쓰지 않고 어구째 고른다. "계단"은 받침이 있어 "으로", "엘리베이터"는
            // 받침이 없어 "로"가 붙는다 — "%s로"처럼 획일적으로 이으면 "계단로"가 된다.
            String transport = meta.transport() == EdgeType.ELEVATOR ? "엘리베이터로" : "계단으로";
            String direction = meta.toFloorOrder() > meta.fromFloorOrder() ? "올라가세요" : "내려가세요";
            return "%s %s층까지 %s".formatted(transport, meta.toFloor(), direction);
        }

        /**
         * 출입구처럼 이름만으로는 어느 건물인지 알 수 없는 노드에 건물명을 붙인다.
         *
         * <p>{@code display_name}이 "정문"뿐이면 "정문에서 출발합니다"가 되어 어느 건물인지
         * 알 수 없다. API.md 예시의 "공학관 정문에서 출발합니다"가 이 보정을 전제한다.
         */
        private static String qualifiedName(GraphSnapshot graph, GraphNode node) {
            String own = node.displayName() != null ? node.displayName() : node.name();
            if (own == null) {
                return null;
            }
            if (node.nodeType() != NodeType.ENTRANCE) {
                return own;
            }
            GraphNode building = graph.symbolicAncestor(node.id());
            return building == null || building.name() == null ? own : building.name() + " " + own;
        }
    }

    private record Event(int index, StepType type, RouteStep.FloorChangeMeta meta) {
    }

    private record Segment(EdgeRef edge, GraphNode from, GraphNode to, GraphNode building, boolean shared) {
        Long visibleBuildingId() {
            return edge.indoor() ? buildingId(building) : null;
        }

        int direction() {
            return shared || from.floor() == null || to.floor() == null
                    ? 0 : Integer.compare(to.floorOrder(), from.floorOrder());
        }
    }
}
