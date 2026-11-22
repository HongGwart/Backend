package com.honggwart.map.domain.routing.domain.instruction;

import static com.honggwart.map.helper.GraphFixtures.child;
import static com.honggwart.map.helper.GraphFixtures.edge;
import static com.honggwart.map.helper.GraphFixtures.node;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.honggwart.map.domain.graph.domain.EdgeType;
import com.honggwart.map.domain.node.domain.NodeType;
import com.honggwart.map.domain.routing.domain.graph.EdgeRef;
import com.honggwart.map.domain.routing.domain.graph.GraphNode;
import com.honggwart.map.domain.routing.domain.graph.GraphSnapshot;

/**
 * ROUTING.md "검증 &gt; StepExtractorTest"와 "EdgeIndoorTest"의 항목을 그대로 옮긴다.
 */
class StepExtractorTest {

    private static List<RouteStep> extract(List<GraphNode> nodes, List<EdgeRef> edges) {
        GraphSnapshot graph = GraphSnapshot.of(nodes, edges);
        List<Long> nodePath = nodes.stream().map(GraphNode::id).toList();
        List<Long> edgePath = edges.stream().map(EdgeRef::edgeId).toList();
        return StepExtractor.extract(graph, nodePath, edgePath);
    }

    // ── 회전 ────────────────────────────────────────────────────────────────

    @Test
    @DisplayName("직선 경로 → 출발 이벤트, 보행 구간, 도착 이벤트")
    void straightPathSeparatesDepartureFromWalking() {
        List<RouteStep> steps = extract(
                List.of(node(1, 37.5510, 126.9250, 0),
                        node(2, 37.5513, 126.9250, 0),
                        node(3, 37.5516, 126.9250, 0)),
                List.of(edge(101, 1, 2, 30, EdgeType.OUTDOOR_PATH, false),
                        edge(102, 2, 3, 30, EdgeType.OUTDOOR_PATH, false)));

        assertThat(steps).extracting(RouteStep::type)
                .containsExactly(StepType.DEPART, StepType.WALK, StepType.ARRIVE);
        // 출발·도착은 지점 이벤트이며 실제 거리는 WALK에만 담긴다.
        assertThat(steps.getFirst().distanceMeters()).isZero();
        assertThat(steps.getFirst().durationSeconds()).isZero();
        assertThat(steps.getFirst().polylineRange()).isEqualTo(new RouteStep.PolylineRange(0, 0));
        assertThat(steps.get(1).distanceMeters()).isEqualTo(60.0);
        assertThat(steps.get(1).polylineRange()).isEqualTo(new RouteStep.PolylineRange(0, 2));
        assertThat(steps.getLast().polylineRange()).isEqualTo(new RouteStep.PolylineRange(2, 2));
    }

    @Test
    @DisplayName("외길이 왼쪽으로 꺾여도 보행 안내는 한 구간이다")
    void bendWithoutAlternativeDoesNotAddTurnCue() {
        List<RouteStep> steps = extract(
                List.of(node(1, 37.5510, 126.9250, 0),
                        node(2, 37.5513, 126.9250, 0),   // 북진
                        node(3, 37.5513, 126.9245, 0)),  // 서진 → 좌회전
                List.of(edge(101, 1, 2, 30, EdgeType.OUTDOOR_PATH, false),
                        edge(102, 2, 3, 40, EdgeType.OUTDOOR_PATH, false)));

        assertThat(steps).extracting(RouteStep::type)
                .containsExactly(StepType.DEPART, StepType.WALK, StepType.ARRIVE);
        assertThat(steps.get(1).instruction()).doesNotContain("좌회전", "우회전");
    }

    @Test
    @DisplayName("실외 갈림길 회전은 WALK 문구에서 갈림길까지의 거리와 함께 안내한다")
    void outdoorForkAddsDirectionToWalkingInstruction() {
        GraphSnapshot graph = GraphSnapshot.of(
                List.of(node(1, 37.5510, 126.9250, 0),
                        node(2, 37.5513, 126.9250, 0),
                        node(3, 37.5513, 126.9255, 0),
                        node(4, 37.5516, 126.9250, 0)),
                List.of(edge(101, 1, 2, 30, EdgeType.OUTDOOR_PATH, false),
                        edge(102, 2, 3, 40, EdgeType.OUTDOOR_PATH, false),
                        edge(103, 2, 4, 20, EdgeType.OUTDOOR_PATH, false)));

        List<RouteStep> steps = StepExtractor.extract(graph, List.of(1L, 2L, 3L), List.of(101L, 102L));
        assertThat(steps).extracting(RouteStep::type)
                .containsExactly(StepType.DEPART, StepType.WALK, StepType.ARRIVE);
        assertThat(steps.get(1).instruction()).contains("30m", "우회전").doesNotContain("좌회전");

        List<RouteStep> reverse = StepExtractor.extract(graph, List.of(3L, 2L, 1L), List.of(102L, 101L));
        assertThat(reverse.get(1).instruction()).contains("40m", "좌회전").doesNotContain("우회전");
    }

    @Test
    @DisplayName("실내 좌회전(양쪽 간선 실내) → TURN 미생성")
    void indoorTurnIsSuppressed() {
        List<RouteStep> steps = extract(
                List.of(node(1, 37.5510, 126.9250, 1),
                        node(2, 37.5513, 126.9250, 1),
                        node(3, 37.5513, 126.9245, 1)),
                List.of(edge(101, 1, 2, 30, EdgeType.CORRIDOR, true),
                        edge(102, 2, 3, 40, EdgeType.CORRIDOR, true)));

        // 실내 복도의 회전은 사용자에게 노출하지 않는다(SPEC_ALIGNMENT.md §5-2 미제공 확정).
        assertThat(steps).extracting(RouteStep::type)
                .containsExactly(StepType.DEPART, StepType.WALK, StepType.ARRIVE);
    }

    @Test
    @DisplayName("경계 회전(진입 실외 + 진출 실내, Δ ≥ τ) → TURN 미생성, ENTER_BUILDING만")
    void boundaryTurnProducesOnlyEnterBuilding() {
        List<RouteStep> steps = extract(
                List.of(node(1, 37.5510, 126.9250, 0),
                        child(2, 37.5513, 126.9250, 1, NodeType.ENTRANCE, "정문", null),
                        node(3, 37.5513, 126.9245, 1)),
                List.of(edge(101, 1, 2, 30, EdgeType.OUTDOOR_PATH, false),
                        edge(102, 2, 3, 40, EdgeType.CORRIDOR, true)));

        // 90° 꺾이지만 회전 지시는 나가지 않는다 — ENTER_BUILDING이 이미 그 지점을 안내한다.
        assertThat(steps).extracting(RouteStep::type)
                .containsExactly(StepType.DEPART, StepType.WALK, StepType.ENTER_BUILDING, StepType.WALK, StepType.ARRIVE);
    }

    @Test
    @DisplayName("완만한 곡선(5개 노드, 각 Δ < τ) → 회전 step 0개, polylineRange로 흡수")
    void gentleCurveIsAbsorbedIntoRange() {
        List<RouteStep> steps = extract(
                List.of(node(1, 37.5510, 126.92500, 0),
                        node(2, 37.5513, 126.92500, 0),
                        node(3, 37.5516, 126.92506, 0),
                        node(4, 37.5519, 126.92518, 0),
                        node(5, 37.5522, 126.92536, 0)),
                List.of(edge(101, 1, 2, 33, EdgeType.OUTDOOR_PATH, false),
                        edge(102, 2, 3, 34, EdgeType.OUTDOOR_PATH, false),
                        edge(103, 3, 4, 35, EdgeType.OUTDOOR_PATH, false),
                        edge(104, 4, 5, 36, EdgeType.OUTDOOR_PATH, false)));

        assertThat(steps).extracting(RouteStep::type)
                .containsExactly(StepType.DEPART, StepType.WALK, StepType.ARRIVE);
        // 곡선의 모든 점이 하나의 step 구간 안에 남는다 — polyline에는 그대로 있다.
        assertThat(steps.get(1).polylineRange()).isEqualTo(new RouteStep.PolylineRange(0, 4));
        assertThat(steps.get(1).distanceMeters()).isEqualTo(138.0);
    }

    // ── 층 이동 ──────────────────────────────────────────────────────────────

    @Test
    @DisplayName("1층 → 5층 엘리베이터 → FLOOR_CHANGE.meta.transport = ELEVATOR")
    void elevatorProducesFloorChange() {
        List<RouteStep> steps = extract(
                List.of(node(1, 37.5510, 126.9250, 1),
                        node(2, 37.5511, 126.9250, 1),
                        node(3, 37.5511, 126.9250, 5)),
                List.of(edge(101, 1, 2, 10, EdgeType.CORRIDOR, true),
                        edge(102, 2, 3, 20, EdgeType.ELEVATOR, true)));

        RouteStep floorChange = steps.stream()
                .filter(step -> step.type() == StepType.FLOOR_CHANGE).findFirst().orElseThrow();
        assertThat(floorChange.meta().transport()).isEqualTo(EdgeType.ELEVATOR);
        assertThat(floorChange.meta().fromFloor()).isEqualTo("1");
        assertThat(floorChange.meta().toFloor()).isEqualTo("5");
        assertThat(floorChange.instruction()).isEqualTo("엘리베이터로 5층까지 올라가세요");
        // context.floor는 도착 층이다(API.md §2).
        assertThat(floorChange.context().floor()).isEqualTo("5");
    }

    @Test
    @DisplayName("연속 계단은 하나의 FLOOR_CHANGE로 묶인다 (1층 → 5층)")
    void consecutiveStairsMergeIntoOneStep() {
        List<RouteStep> steps = extract(
                List.of(node(1, 37.5510, 126.9250, 1),
                        node(2, 37.5510, 126.9250, 2),
                        node(3, 37.5510, 126.9250, 3),
                        node(4, 37.5510, 126.9250, 5)),
                List.of(edge(101, 1, 2, 4, EdgeType.STAIR, true),
                        edge(102, 2, 3, 4, EdgeType.STAIR, true),
                        edge(103, 3, 4, 8, EdgeType.STAIR, true)));

        List<RouteStep> floorChanges = steps.stream()
                .filter(step -> step.type() == StepType.FLOOR_CHANGE).toList();
        // 간선마다 만들면 "2층까지", "3층까지"가 줄줄이 나온다.
        assertThat(floorChanges).hasSize(1);
        assertThat(floorChanges.getFirst().meta().fromFloor()).isEqualTo("1");
        assertThat(floorChanges.getFirst().meta().toFloor()).isEqualTo("5");
    }

    @Test
    @DisplayName("층 안내 조사가 수단에 맞게 붙는다 — 계단'으로' / 엘리베이터'로'")
    void floorChangeParticleMatchesTransport() {
        List<RouteStep> stairs = extract(
                List.of(node(1, 37.5510, 126.9250, 3), node(2, 37.5510, 126.9250, 1)),
                List.of(edge(101, 1, 2, 8, EdgeType.STAIR, true)));
        List<RouteStep> elevator = extract(
                List.of(node(1, 37.5510, 126.9250, 1), node(2, 37.5510, 126.9250, 5)),
                List.of(edge(101, 1, 2, 20, EdgeType.ELEVATOR, true)));

        // "계단"은 받침이 있어 "으로"다. "%s로"처럼 획일적으로 이으면 "계단로"가 된다.
        assertThat(stairs).filteredOn(step -> step.type() == StepType.FLOOR_CHANGE)
                .singleElement()
                .satisfies(step -> assertThat(step.instruction()).isEqualTo("계단으로 1층까지 내려가세요"));
        assertThat(elevator).filteredOn(step -> step.type() == StepType.FLOOR_CHANGE)
                .singleElement()
                .satisfies(step -> assertThat(step.instruction()).isEqualTo("엘리베이터로 5층까지 올라가세요"));
    }

    @Test
    @DisplayName("수단이 바뀌면 묶지 않는다 (계단 → 엘리베이터)")
    void differentTransportDoesNotMerge() {
        List<RouteStep> steps = extract(
                List.of(node(1, 37.5510, 126.9250, 1),
                        node(2, 37.5510, 126.9250, 2),
                        node(3, 37.5510, 126.9250, 5)),
                List.of(edge(101, 1, 2, 4, EdgeType.STAIR, true),
                        edge(102, 2, 3, 20, EdgeType.ELEVATOR, true)));

        assertThat(steps).filteredOn(step -> step.type() == StepType.FLOOR_CHANGE)
                .hasSize(2)
                .extracting(step -> step.meta().transport())
                .containsExactly(EdgeType.STAIR, EdgeType.ELEVATOR);
    }

    @Test
    @DisplayName("건물 출입에서 가짜 FLOOR_CHANGE가 생기지 않는다 (실외 0 → 출입구 1)")
    void enteringBuildingDoesNotFabricateFloorChange() {
        List<RouteStep> steps = extract(
                List.of(node(1, 37.5510, 126.9250, 0),
                        child(2, 37.5511, 126.9250, 1, NodeType.ENTRANCE, "정문", null),
                        node(3, 37.5512, 126.9250, 1)),
                List.of(edge(101, 1, 2, 12, EdgeType.OUTDOOR_PATH, false),
                        edge(102, 2, 3, 6, EdgeType.DOOR, true)));

        // floor가 0 → 1로 바뀌지만 수직 이동 간선이 아니므로 층 이동이 아니다(V2__seed.sql §0-2).
        assertThat(steps).extracting(RouteStep::type).doesNotContain(StepType.FLOOR_CHANGE);
        assertThat(steps).extracting(RouteStep::type)
                .containsExactly(StepType.DEPART, StepType.WALK, StepType.ENTER_BUILDING, StepType.WALK, StepType.ARRIVE);
    }

    // ── 실내/실외 (EdgeIndoorTest) ───────────────────────────────────────────

    @Test
    @DisplayName("실외 → 실내 전이에서 ENTER_BUILDING이 정확히 1개 생성된다")
    void outdoorToIndoorProducesExactlyOneEnter() {
        List<RouteStep> steps = extract(
                List.of(node(1, 37.5510, 126.9250, 0),
                        node(2, 37.5511, 126.9250, 1),
                        node(3, 37.5512, 126.9250, 1)),
                List.of(edge(101, 1, 2, 12, EdgeType.OUTDOOR_PATH, false),
                        edge(102, 2, 3, 6, EdgeType.CORRIDOR, true)));

        assertThat(steps).filteredOn(step -> step.type() == StepType.ENTER_BUILDING).hasSize(1);
        assertThat(steps).filteredOn(step -> step.type() == StepType.EXIT_BUILDING).isEmpty();
    }

    @Test
    @DisplayName("실내 → 실외 전이에서 EXIT_BUILDING이 정확히 1개 생성된다")
    void indoorToOutdoorProducesExactlyOneExit() {
        List<RouteStep> steps = extract(
                List.of(node(1, 37.5510, 126.9250, 1),
                        node(2, 37.5511, 126.9250, 1),
                        node(3, 37.5512, 126.9250, 0)),
                List.of(edge(101, 1, 2, 6, EdgeType.CORRIDOR, true),
                        edge(102, 2, 3, 12, EdgeType.OUTDOOR_PATH, false)));

        assertThat(steps).filteredOn(step -> step.type() == StepType.EXIT_BUILDING).hasSize(1);
        assertThat(steps).filteredOn(step -> step.type() == StepType.ENTER_BUILDING).isEmpty();
        assertThat(steps.get(2).instruction()).isEqualTo("건물 밖으로 나가세요");
    }

    @Test
    @DisplayName("옥외 계단(STAIR && is_indoor=false)이 실내로 오분류되지 않는다")
    void outdoorStairIsNotMisclassifiedAsIndoor() {
        GraphSnapshot graph = GraphSnapshot.of(
                List.of(node(1, 37.5510, 126.9250, 0),
                        node(2, 37.5511, 126.9250, 1),
                        node(3, 37.5512, 126.9250, 1)),
                List.of(edge(101, 1, 2, 6, EdgeType.STAIR, false),
                        edge(102, 2, 3, 12, EdgeType.OUTDOOR_PATH, false)));
        List<RouteStep> steps = StepExtractor.extract(graph, List.of(1L, 2L, 3L), List.of(101L, 102L));

        // STAIR지만 실외다 — 건물 진입으로 읽으면 안 된다.
        assertThat(steps).extracting(RouteStep::type).doesNotContain(StepType.ENTER_BUILDING);
        // 층은 실제로 바뀌므로 FLOOR_CHANGE는 나온다(수직 이동 간선이므로).
        assertThat(steps).filteredOn(step -> step.type() == StepType.FLOOR_CHANGE).hasSize(1);
        assertThat(StepExtractor.polylineIndoorFlags(graph, 3, List.of(101L, 102L)))
                .containsExactly(false, false, false);
    }

    @Test
    @DisplayName("polyline[i].indoor가 edgePath[i]와 일치하고 마지막 점은 직전 값을 복사한다")
    void polylineIndoorFlagsFollowEdges() {
        GraphSnapshot graph = GraphSnapshot.of(
                List.of(node(1, 37.5510, 126.9250, 0),
                        node(2, 37.5511, 126.9250, 1),
                        node(3, 37.5512, 126.9250, 1)),
                List.of(edge(101, 1, 2, 12, EdgeType.OUTDOOR_PATH, false),
                        edge(102, 2, 3, 6, EdgeType.CORRIDOR, true)));

        // 점 0은 자신에서 출발하는 실외 간선, 점 1은 실내 간선, 점 2는 직전(실내) 복사.
        assertThat(StepExtractor.polylineIndoorFlags(graph, 3, List.of(101L, 102L)))
                .containsExactly(false, true, true);
    }

    // ── 부가 필드 ────────────────────────────────────────────────────────────

    @Test
    @DisplayName("context: 실내면 건물 id·이름이, 실외면 null이 담긴다")
    void contextCarriesBuildingOnlyWhenIndoors() {
        List<GraphNode> nodes = List.of(
                node(1, 37.5510, 126.9250, 0, NodeType.SYMBOLIC, "공학관"),
                node(10, 37.5509, 126.9250, 0),
                child(11, 37.5511, 126.9250, 1, NodeType.ENTRANCE, "정문", 1L),
                child(12, 37.5512, 126.9250, 1, NodeType.WAYPOINT, null, 1L));
        List<EdgeRef> edges = List.of(
                edge(101, 10, 11, 12, EdgeType.OUTDOOR_PATH, false),
                edge(102, 11, 12, 6, EdgeType.CORRIDOR, true));
        GraphSnapshot graph = GraphSnapshot.of(nodes, edges);

        List<RouteStep> steps = StepExtractor.extract(graph, List.of(10L, 11L, 12L), List.of(101L, 102L));

        assertThat(steps.getFirst().context().indoor()).isFalse();
        assertThat(steps.getFirst().context().buildingNodeId()).isNull();

        RouteStep enter = steps.get(2);
        assertThat(enter.context().indoor()).isTrue();
        assertThat(enter.context().buildingNodeId()).isEqualTo(1L);
        assertThat(enter.context().buildingName()).isEqualTo("공학관");
        assertThat(enter.instruction()).contains("공학관", "정문");
    }

    @Test
    @DisplayName("DEPART·ARRIVE 문구에 출입구의 건물명이 붙는다")
    void departAndArriveMentionBuildingQualifiedEntrance() {
        List<GraphNode> nodes = List.of(
                node(1, 37.5510, 126.9250, 0, NodeType.SYMBOLIC, "공학관"),
                child(11, 37.5511, 126.9250, 1, NodeType.ENTRANCE, "정문", 1L),
                node(50, 37.5514, 126.9250, 0, NodeType.POI, "학생회관 카페"));
        GraphSnapshot graph = GraphSnapshot.of(nodes,
                List.of(edge(101, 11, 50, 40, EdgeType.OUTDOOR_PATH, false)));

        List<RouteStep> steps = StepExtractor.extract(graph, List.of(11L, 50L), List.of(101L));

        // "정문에서 출발합니다"로는 어느 건물인지 알 수 없다.
        assertThat(steps.getFirst().instruction()).isEqualTo("공학관 정문에서 출발합니다");
        assertThat(steps.getLast().instruction()).isEqualTo("학생회관 카페에 도착했습니다");

        List<RouteStep> reverse = StepExtractor.extract(graph, List.of(50L, 11L), List.of(101L));
        assertThat(reverse.getFirst().instruction()).isEqualTo("학생회관 카페에서 출발합니다");
        assertThat(reverse.getLast().instruction()).isEqualTo("공학관 정문에 도착했습니다");
    }

    @Test
    @DisplayName("road: 실외는 roadName, 실내는 corridorName에서 온다")
    void roadComesFromMatchingProperty() {
        GraphSnapshot graph = GraphSnapshot.of(
                List.of(node(1, 37.5510, 126.9250, 0),
                        node(2, 37.5513, 126.9250, 1),
                        node(3, 37.5514, 126.9250, 1)),
                List.of(edge(101, 1, 2, 30, EdgeType.OUTDOOR_PATH, false, Map.of("roadName", "와우산로")),
                        edge(102, 2, 3, 10, EdgeType.CORRIDOR, true, Map.of("corridorName", "1층 중앙복도"))));

        List<RouteStep> steps = StepExtractor.extract(graph, List.of(1L, 2L, 3L), List.of(101L, 102L));

        assertThat(steps.getFirst().road()).isEqualTo("와우산로");
        assertThat(steps.get(3).road()).isEqualTo("1층 중앙복도");
    }

    @Test
    @DisplayName("landmark: 경로 옆의 인접 POI에서 파생된다")
    void landmarkDerivedFromAdjacentPoi() {
        GraphSnapshot graph = GraphSnapshot.of(
                List.of(node(1, 37.5510, 126.9250, 0),
                        node(2, 37.5513, 126.9250, 0),
                        node(3, 37.5516, 126.9250, 0),
                        new GraphNode(320, 37.5513, 126.9248, 0, NodeType.POI,
                                "다윈브이스토리미술학원", "다윈브이스토리미술학원", null,
                                Map.of("landmark", true))),
                List.of(edge(101, 1, 2, 30, EdgeType.OUTDOOR_PATH, false),
                        edge(102, 2, 3, 30, EdgeType.OUTDOOR_PATH, false),
                        edge(103, 2, 320, 18, EdgeType.OUTDOOR_PATH, false)));

        List<RouteStep> steps = StepExtractor.extract(graph, List.of(1L, 2L, 3L), List.of(101L, 102L));

        // 랜드마크는 대개 경로 위가 아니라 옆에 있으므로 이웃까지 살펴야 찾아진다.
        assertThat(steps.get(1).landmark()).isNotNull();
        assertThat(steps.get(1).landmark().name()).isEqualTo("다윈브이스토리미술학원");
    }

    @Test
    @DisplayName("step 거리의 합이 전체 경로 거리와 같다")
    void stepDistancesSumToTotal() {
        List<RouteStep> steps = extract(
                List.of(node(1, 37.5510, 126.9250, 0),
                        node(2, 37.5513, 126.9250, 0),
                        node(3, 37.5513, 126.9245, 0),
                        node(4, 37.5516, 126.9245, 0)),
                List.of(edge(101, 1, 2, 30, EdgeType.OUTDOOR_PATH, false),
                        edge(102, 2, 3, 40, EdgeType.OUTDOOR_PATH, false),
                        edge(103, 3, 4, 50, EdgeType.OUTDOOR_PATH, false)));

        double total = steps.stream().mapToDouble(RouteStep::distanceMeters).sum();
        assertThat(total).isEqualTo(120.0, within(1e-9));
    }

    @Test
    @DisplayName("durationSeconds는 거리 / 1.2 m/s")
    void durationDerivedFromWalkingSpeed() {
        List<RouteStep> steps = extract(
                List.of(node(1, 37.5510, 126.9250, 0), node(2, 37.5513, 126.9250, 0)),
                List.of(edge(101, 1, 2, 120, EdgeType.OUTDOOR_PATH, false)));

        assertThat(steps.get(1).durationSeconds()).isEqualTo(Math.round(120 / 1.2));
    }

    @Test
    @DisplayName("출발지 = 목적지면 DEPART·ARRIVE만 남는다")
    void sameOriginAndDestination() {
        GraphSnapshot graph = GraphSnapshot.of(
                List.of(node(1, 37.5510, 126.9250, 0)), List.of());

        List<RouteStep> steps = StepExtractor.extract(graph, List.of(1L), List.of());

        assertThat(steps).extracting(RouteStep::type)
                .containsExactly(StepType.DEPART, StepType.ARRIVE);
        assertThat(steps).allSatisfy(step -> assertThat(step.distanceMeters()).isZero());
    }

    // ── 좌표·방위 (API.md §2 steps[].lat/lng/bearing) ────────────────────────

    @Test
    @DisplayName("step의 lat·lng는 polylineRange가 시작하는 노드의 좌표다")
    void stepCoordinatesMatchRangeStartNode() {
        List<GraphNode> nodes = List.of(
                node(1, 37.5510, 126.9250, 0),
                node(2, 37.5513, 126.9250, 0),
                node(3, 37.5513, 126.9245, 0),
                node(4, 37.5516, 126.9245, 0));
        List<RouteStep> steps = extract(nodes,
                List.of(edge(101, 1, 2, 30, EdgeType.OUTDOOR_PATH, false),
                        edge(102, 2, 3, 40, EdgeType.OUTDOOR_PATH, false),
                        edge(103, 3, 4, 50, EdgeType.OUTDOOR_PATH, false)));

        // 클라이언트가 polyline을 역참조하지 않아도 되도록 같은 점을 중복해 싣는다.
        assertThat(steps).allSatisfy(step -> {
            GraphNode start = nodes.get(step.polylineRange().start());
            assertThat(step.lat()).isEqualTo(start.lat());
            assertThat(step.lng()).isEqualTo(start.lng());
        });
    }

    @Test
    @DisplayName("보행의 bearing은 처음 진행 방향이고 ARRIVE는 마지막 간선의 방향이다")
    void bearingIsOutgoingDirectionAndArriveCopiesPrevious() {
        List<RouteStep> steps = extract(
                List.of(node(1, 37.5510, 126.9250, 0),
                        node(2, 37.5513, 126.9250, 0),   // 북진
                        node(3, 37.5513, 126.9245, 0)),  // 서진 → 좌회전
                List.of(edge(101, 1, 2, 30, EdgeType.OUTDOOR_PATH, false),
                        edge(102, 2, 3, 40, EdgeType.OUTDOOR_PATH, false)));

        assertThat(steps).extracting(RouteStep::type)
                .containsExactly(StepType.DEPART, StepType.WALK, StepType.ARRIVE);
        assertThat(steps.getFirst().bearing()).isEqualTo(0.0, within(0.1));
        assertThat(steps.get(1).bearing()).isEqualTo(0.0, within(0.1));
        assertThat(steps.getLast().bearing()).isEqualTo(270.0, within(0.1));
    }

    @Test
    @DisplayName("수직 이동 step의 bearing은 null이다")
    void verticalTransportHasNoBearing() {
        List<RouteStep> steps = extract(
                List.of(node(1, 37.5510, 126.9250, 1),
                        node(2, 37.5511, 126.9250, 1),
                        node(3, 37.5511, 126.9250, 5)),
                List.of(edge(101, 1, 2, 10, EdgeType.CORRIDOR, true),
                        edge(102, 2, 3, 20, EdgeType.ELEVATOR, true)));

        // 0.0으로 채우면 "정북"이라는 틀린 신호가 된다 — 수평 방위가 없으면 없다고 말한다.
        assertThat(steps).filteredOn(step -> step.type() == StepType.FLOOR_CHANGE)
                .singleElement()
                .satisfies(step -> assertThat(step.bearing()).isNull());
        assertThat(steps.getFirst().bearing()).isNotNull();
    }

    @Test
    @DisplayName("출발지 = 목적지면 bearing이 없다")
    void noBearingWhenThereIsNoMovement() {
        GraphSnapshot graph = GraphSnapshot.of(
                List.of(node(1, 37.5510, 126.9250, 0)), List.of());

        List<RouteStep> steps = StepExtractor.extract(graph, List.of(1L), List.of());

        assertThat(steps).allSatisfy(step -> assertThat(step.bearing()).isNull());
        // 좌표는 이동이 없어도 유효하다.
        assertThat(steps).allSatisfy(step -> assertThat(step.lat()).isEqualTo(37.5510));
    }
}
