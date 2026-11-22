package com.honggwart.map.domain.routing.domain.algorithm;

import static com.honggwart.map.helper.GraphFixtures.edge;
import static com.honggwart.map.helper.GraphFixtures.node;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import com.honggwart.map.domain.graph.domain.EdgeType;
import com.honggwart.map.domain.node.domain.NodeType;
import com.honggwart.map.domain.routing.domain.RoutingMode;
import com.honggwart.map.domain.routing.domain.TravelTimePolicy;
import com.honggwart.map.domain.routing.domain.graph.GraphNode;
import com.honggwart.map.domain.routing.domain.graph.GraphSnapshot;

class StairTimeRoutingTest {
    @ParameterizedTest
    @CsvSource({"3,STAIR,16,23.04", "4,STAIR,32,46.08", "5,ELEVATOR,52,62.4"})
    void floorBasedTimeChangesWhichTransportIsPreferred(int toFloor, EdgeType transport,
                                                       int seconds, double cost) {
        GraphSnapshot graph = GraphSnapshot.of(List.of(node(1, 37.55, 126.92, 2),
                        node(2, 37.55, 126.92, toFloor)),
                List.of(edge(11, 1, 2, 1, EdgeType.STAIR, true),
                        edge(12, 1, 2, 999, EdgeType.ELEVATOR, true)));
        Dijkstra.Result result = Dijkstra.search(graph, List.of(1L), List.of(2L), RoutingMode.SHORTEST).orElseThrow();
        assertThat(graph.edge(result.edgePath().getFirst()).edgeType()).isEqualTo(transport);
        assertThat(result.totalCost()).isCloseTo(cost, within(1e-9));
        assertThat(TravelTimePolicy.seconds(graph, result.nodePath(), result.edgePath(), 0, 1)).isEqualTo(seconds);
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void unknownOrSameFloorStairsUseStairSpeedForTimeAndCost(boolean shared) {
        List<GraphNode> nodes = shared
                ? List.of(unknownFloor(1), unknownFloor(2))
                : List.of(node(1, 37.55, 126.92, 0), node(2, 37.551, 126.92, 0));
        GraphSnapshot graph = GraphSnapshot.of(nodes, List.of(edge(11, 1, 2, 12, EdgeType.STAIR, false)));
        Dijkstra.Result result = Dijkstra.search(graph, List.of(1L), List.of(2L), RoutingMode.SHORTEST).orElseThrow();
        assertThat(result.totalCost()).isCloseTo(21.6, within(1e-9));
        assertThat(TravelTimePolicy.seconds(graph, result.nodePath(), result.edgePath(), 0, 1)).isEqualTo(15);
    }

    private static GraphNode unknownFloor(long id) {
        return new GraphNode(id, 37.55, 126.92, null, 0, NodeType.VERTICAL_LINK,
                null, null, null, Map.of(), 90L);
    }
}
