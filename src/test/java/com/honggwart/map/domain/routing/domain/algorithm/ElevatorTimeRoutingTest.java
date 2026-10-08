package com.honggwart.map.domain.routing.domain.algorithm;

import static com.honggwart.map.helper.GraphFixtures.edge;
import static com.honggwart.map.helper.GraphFixtures.node;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import com.honggwart.map.domain.graph.domain.EdgeType;
import com.honggwart.map.domain.node.domain.NodeType;
import com.honggwart.map.domain.routing.domain.RoutingMode;
import com.honggwart.map.domain.routing.domain.TravelTimePolicy;
import com.honggwart.map.domain.routing.domain.graph.GraphNode;
import com.honggwart.map.domain.routing.domain.graph.GraphSnapshot;
import com.honggwart.map.domain.routing.domain.instruction.RouteStep;
import com.honggwart.map.domain.routing.domain.instruction.StepExtractor;
import com.honggwart.map.domain.routing.domain.instruction.StepType;

class ElevatorTimeRoutingTest {
    @ParameterizedTest
    @CsvSource({"1,4", "4,1"})
    void intermediateFloorsDoNotRepeatWaitOrDoorTime(long from, long to) {
        List<GraphNode> nodes = List.of(floor(1, 2), floor(2, 3), floor(3, 4), floor(4, 5));
        GraphSnapshot split = GraphSnapshot.of(nodes, List.of(
                edge(11, 1, 2, 3, EdgeType.ELEVATOR, true),
                edge(12, 2, 3, 3, EdgeType.ELEVATOR, true),
                edge(13, 3, 4, 3, EdgeType.ELEVATOR, true)));
        // 저장된 weight나 간선 분할 수가 아닌 층수와 탑승 횟수로 계산한다.
        GraphSnapshot direct = GraphSnapshot.of(nodes,
                List.of(edge(14, 1, 4, 999, EdgeType.ELEVATOR, true)));
        for (GraphSnapshot graph : List.of(split, direct)) {
            Dijkstra.Result result = route(graph, from, to, RoutingMode.SHORTEST);
            assertThat(result.totalCost()).isCloseTo(62.4, within(1e-9));
            assertThat(seconds(graph, result)).isEqualTo(52);
            assertThat(StepExtractor.extract(graph, result.nodePath(), result.edgePath()))
                    .filteredOn(s -> s.type() == StepType.FLOOR_CHANGE)
                    .singleElement().satisfies(step -> {
                        assertThat(step.distanceMeters()).isZero();
                        assertThat(step.durationSeconds()).isEqualTo(52);
                    });
        }
    }

    @Test
    void walkingBetweenRidesAddsAnotherWaitAndDoorTime() {
        GraphSnapshot graph = GraphSnapshot.of(
                List.of(floor(1, 2), floor(2, 3), floor(3, 3), floor(4, 5)),
                List.of(edge(11, 1, 2, 3, EdgeType.ELEVATOR, true),
                        edge(12, 2, 3, 6, EdgeType.CORRIDOR, true),
                        edge(13, 3, 4, 6, EdgeType.ELEVATOR, true)));
        Dijkstra.Result result = route(graph, 1, 4, RoutingMode.SHORTEST);
        assertThat(seconds(graph, result)).isEqualTo(97); // 44초 + 보행 5초 + 재탑승 48초
        assertThat(result.totalCost()).isCloseTo(116.4, within(1e-9));
        assertThat(StepExtractor.extract(graph, result.nodePath(), result.edgePath()))
                .filteredOn(s -> s.type() == StepType.FLOOR_CHANGE)
                .extracting(RouteStep::durationSeconds).containsExactly(44L, 48L);
    }

    @Test
    void waitingMakesShortStairsPreferableButModeStillApplies() {
        GraphSnapshot graph = GraphSnapshot.of(List.of(floor(1, 2), floor(2, 3)),
                List.of(edge(11, 1, 2, 3, EdgeType.ELEVATOR, true),
                        edge(12, 1, 2, 30, EdgeType.STAIR, true)));
        assertThat(route(graph, 1, 2, RoutingMode.SHORTEST).edgePath()).containsExactly(12L);
        Dijkstra.Result avoidingStairs = route(graph, 1, 2, RoutingMode.STAIR_AVOIDANCE);
        assertThat(avoidingStairs.edgePath()).containsExactly(11L);
        assertThat(avoidingStairs.totalCost()).isCloseTo(42.24, within(1e-9));
        assertThat(seconds(graph, avoidingStairs)).isEqualTo(44); // 모드 할인은 응답 시간에 적용하지 않는다.
    }

    @Test
    void retainsOnboardArrivalEvenWhenStairsReachIntermediateFloorMoreCheaply() {
        GraphSnapshot graph = GraphSnapshot.of(List.of(floor(1, 2), floor(2, 3), floor(3, 5)),
                List.of(edge(11, 1, 2, 40, EdgeType.STAIR, true),
                        edge(12, 1, 2, 3, EdgeType.ELEVATOR, true),
                        edge(13, 2, 3, 6, EdgeType.ELEVATOR, true)));
        // 3층까지는 계단 23.04 < 엘리베이터 52.8이지만, 계단 도착 후에는 탑승 비용 40초가 다시 필요하다.
        Dijkstra.Result result = route(graph, 1, 3, RoutingMode.SHORTEST);
        assertThat(result.edgePath()).containsExactly(12L, 13L);
        assertThat(result.totalCost()).isCloseTo(62.4, within(1e-9));
        assertThat(seconds(graph, result)).isEqualTo(52);

        Dijkstra.Result multiSource = Dijkstra.search(graph, List.of(1L, 2L), List.of(3L),
                RoutingMode.SHORTEST).orElseThrow();
        assertThat(multiSource.usedSource()).isEqualTo(2);
        assertThat(seconds(graph, multiSource)).isEqualTo(48); // 출발지는 아직 탑승 전이다.
    }

    @Test
    void unknownFloorUsesLegacyMovementEstimateAndOneBoardingOverhead() {
        GraphSnapshot graph = GraphSnapshot.of(List.of(unknownFloor(1), unknownFloor(2), unknownFloor(3)),
                List.of(edge(11, 1, 2, 3, EdgeType.ELEVATOR, true),
                        edge(12, 2, 3, 3, EdgeType.ELEVATOR, true)));
        Dijkstra.Result result = route(graph, 1, 3, RoutingMode.SHORTEST);
        assertThat(seconds(graph, result)).isEqualTo(45); // 40초 + 6 / 1.2
        assertThat(result.totalCost()).isCloseTo(54, within(1e-9));
    }

    private static GraphNode floor(long id, int floor) {
        return node(id, 37.55, 126.92, floor);
    }

    private static GraphNode unknownFloor(long id) {
        return new GraphNode(id, 37.55, 126.92, null, 0, NodeType.VERTICAL_LINK,
                null, null, null, Map.of(), 90L);
    }

    private static Dijkstra.Result route(GraphSnapshot graph, long from, long to, RoutingMode mode) {
        return Dijkstra.search(graph, List.of(from), List.of(to), mode).orElseThrow();
    }

    private static double seconds(GraphSnapshot graph, Dijkstra.Result result) {
        return TravelTimePolicy.seconds(graph, result.nodePath(), result.edgePath(), 0, result.edgePath().size());
    }
}
