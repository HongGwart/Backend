package com.honggwart.map.domain.routing.domain.instruction;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

import java.util.List;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import com.honggwart.map.domain.graph.domain.EdgeType;
import com.honggwart.map.domain.routing.domain.algorithm.Dijkstra;
import com.honggwart.map.domain.routing.application.GraphRegistry;
import com.honggwart.map.domain.routing.domain.graph.GraphSnapshot;
import com.honggwart.map.domain.routing.domain.RoutingMode;
import com.honggwart.map.helper.IntegrationTest;

/**
 * 실제 시드 경로에서 step이 기대대로 나오는지 검증한다.
 *
 * <p>단위 테스트는 손으로 만든 좌표를 쓰지만, 여기서는 <b>V2 시드의 실제 좌표</b>가 방위각 계산을
 * 거쳐 설계 의도대로 회전을 만들어내는지 확인한다. 시드를 설계할 때 "303과 305에서 우회전,
 * 307→309→305는 완만한 곡선이라 회전 없음"을 의도했는데, 그 의도가 좌표에 제대로 반영됐는지는
 * 실제로 돌려봐야만 알 수 있다.
 */
class SeedStepExtractionTest extends IntegrationTest {

    private static final long 공학관_101호 = 103L;
    private static final long 학생회관_카페 = 201L;

    @Autowired
    private GraphRegistry graphRegistry;

    private List<RouteStep> stepsFor(long from, long to, RoutingMode mode) {
        GraphSnapshot graph = graphRegistry.snapshot();
        Dijkstra.Result result = Dijkstra.search(graph, List.of(from), List.of(to), mode).orElseThrow();
        return StepExtractor.extract(graph, result.nodePath(), result.edgePath());
    }

    @Test
    @DisplayName("공학관 101호 → 학생회관 카페: 건물 이탈 → 우회전 → 건물 진입 순서로 안내된다")
    void producesExpectedStepSequenceOnSeedPath() {
        List<RouteStep> steps = stepsFor(공학관_101호, 학생회관_카페, RoutingMode.SHORTEST);

        // 경로: 103 → 401 → 12(후문) → 307 → 309 → 305 → 31(정문) → 601 → 201
        assertThat(steps).extracting(RouteStep::type).containsExactly(
                StepType.DEPART, StepType.WALK,
                StepType.EXIT_BUILDING, StepType.WALK,   // 후문(12)에서 실내 → 실외
                StepType.TURN_RIGHT, StepType.WALK, // 305에서 북북동(19°) → 동(90°), Δ=+71°
                StepType.ENTER_BUILDING, StepType.WALK, // 학생회관 정문(31)에서 실외 → 실내
                StepType.ARRIVE);
    }

    @Test
    @DisplayName("완만한 곡선 구간(307 → 309 → 305)에서는 회전 step이 생기지 않는다")
    void gentleCurveOnSeedProducesNoTurn() {
        List<RouteStep> steps = stepsFor(공학관_101호, 학생회관_카페, RoutingMode.SHORTEST);

        // 각 구간의 Δ가 20° 미만이라 직진으로 흡수된다 — 회전은 305에서 딱 한 번뿐이어야 한다.
        assertThat(steps).filteredOn(step ->
                        step.type() == StepType.TURN_LEFT || step.type() == StepType.TURN_RIGHT)
                .hasSize(1);
    }

    @Test
    @DisplayName("step 거리 합이 경로 총 거리(177m)와 일치한다")
    void stepDistancesSumToRouteDistance() {
        List<RouteStep> steps = stepsFor(공학관_101호, 학생회관_카페, RoutingMode.SHORTEST);

        double total = steps.stream().mapToDouble(RouteStep::distanceMeters).sum();
        assertThat(total).isEqualTo(177.0, within(1e-6));
    }

    @Test
    @DisplayName("실내 우선 경로도 공용 연결통로를 거칠 때 실제 건물 경계를 안내한다")
    void indoorPreferredRouteHasNoOutdoorTurns() {
        List<RouteStep> steps = stepsFor(공학관_101호, 학생회관_카페, RoutingMode.INDOOR_PREFERRED);

        // 경로: 103 → 401 → 601 → 201 (전 구간 실내)
        assertThat(steps).extracting(RouteStep::type).containsExactly(StepType.DEPART, StepType.WALK,
                StepType.EXIT_BUILDING, StepType.WALK, StepType.ENTER_BUILDING, StepType.WALK, StepType.ARRIVE);
        assertThat(steps).allSatisfy(step -> assertThat(step.context().indoor()).isTrue());
        assertThat(steps.get(2).context().buildingNodeId()).isNull();
        assertThat(steps.get(2).instruction()).isEqualTo("공학관에서 공용 통로로 이동하세요");
        assertThat(steps.get(4).context().buildingName()).isEqualTo("학생회관");
        assertThat(steps.getFirst().context().indoor()).isTrue();
        assertThat(steps.getFirst().road()).isEqualTo("공학관 1층 중앙복도");
    }

    @Test
    @DisplayName("건물 내 층 이동은 연속 계단이 하나의 FLOOR_CHANGE로 묶인다 (3층 → 5층)")
    void stairsWithinBuildingMergeIntoSingleFloorChange() {
        List<RouteStep> steps = stepsFor(414L, 101L, RoutingMode.SHORTEST);

        // 414 → 412 → 413 은 STAIR 2개지만 안내는 하나여야 한다.
        List<RouteStep> floorChanges = steps.stream()
                .filter(step -> step.type() == StepType.FLOOR_CHANGE).toList();
        assertThat(floorChanges).hasSize(1);
        assertThat(floorChanges.getFirst().durationSeconds()).isEqualTo(32);
        assertThat(floorChanges.getFirst().meta().fromFloor()).isEqualTo("3");
        assertThat(floorChanges.getFirst().meta().toFloor()).isEqualTo("5");
        assertThat(floorChanges.getFirst().meta().transport()).isEqualTo(EdgeType.STAIR);
        assertThat(floorChanges.getFirst().instruction()).isEqualTo("계단으로 5층까지 올라가세요");
    }

    @Test
    @DisplayName("계단 회피 경로는 엘리베이터 FLOOR_CHANGE를 낸다")
    void stairAvoidanceProducesElevatorFloorChange() {
        List<RouteStep> steps = stepsFor(공학관_101호, 101L, RoutingMode.STAIR_AVOIDANCE);

        RouteStep floorChange = steps.stream()
                .filter(step -> step.type() == StepType.FLOOR_CHANGE).findFirst().orElseThrow();
        assertThat(floorChange.meta().transport()).isEqualTo(EdgeType.ELEVATOR);
        assertThat(floorChange.context().buildingName()).isEqualTo("공학관");
    }

    @Test
    @DisplayName("polyline indoor 플래그 개수가 노드 수와 같다")
    void polylineFlagsMatchNodeCount() {
        GraphSnapshot graph = graphRegistry.snapshot();
        Dijkstra.Result result = Dijkstra
                .search(graph, List.of(공학관_101호), List.of(학생회관_카페), RoutingMode.SHORTEST).orElseThrow();

        List<Boolean> flags = StepExtractor.polylineIndoorFlags(graph, result.nodePath().size(), result.edgePath());

        assertThat(flags).hasSize(result.nodePath().size());
        // 첫 구간(103→401)은 실내, 마지막 점은 직전(실내) 복사.
        assertThat(flags.getFirst()).isTrue();
        assertThat(flags.getLast()).isTrue();
    }
}
