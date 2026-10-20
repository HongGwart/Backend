package com.honggwart.map.domain.routing.domain.algorithm;

import static com.honggwart.map.helper.GraphFixtures.child;
import static com.honggwart.map.helper.GraphFixtures.edge;
import static com.honggwart.map.helper.GraphFixtures.node;
import static com.honggwart.map.helper.GraphFixtures.oneWay;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.honggwart.map.domain.graph.domain.EdgeType;
import com.honggwart.map.domain.node.domain.NodeType;
import com.honggwart.map.domain.routing.domain.graph.GraphSnapshot;
import com.honggwart.map.domain.routing.domain.RoutingMode;

/**
 * 손으로 만든 그래프에서 최단 경로의 순서·총 가중치를 검증한다 (ROUTING.md "검증 &gt; DijkstraTest").
 */
class DijkstraTest {

    /**
     * <pre>
     *   1 --10-- 2 --10-- 3
     *    \                /
     *     ---- 25 --------
     * 우회(20)가 직행(25)보다 싸다.
     * </pre>
     */
    private static GraphSnapshot detourIsCheaper() {
        return GraphSnapshot.of(
                List.of(node(1, 37.5510, 126.9250, 0),
                        node(2, 37.5513, 126.9250, 0),
                        node(3, 37.5516, 126.9250, 0)),
                List.of(edge(101, 1, 2, 10, EdgeType.OUTDOOR_PATH, false),
                        edge(102, 2, 3, 10, EdgeType.OUTDOOR_PATH, false),
                        edge(103, 1, 3, 25, EdgeType.OUTDOOR_PATH, false)));
    }

    @Test
    @DisplayName("최단 경로의 노드 순서와 총 가중치가 정확하다")
    void findsShortestPathWithCorrectOrderAndCost() {
        Optional<Dijkstra.Result> result =
                Dijkstra.search(detourIsCheaper(), List.of(1L), List.of(3L), RoutingMode.SHORTEST);

        assertThat(result).isPresent();
        assertThat(result.get().nodePath()).containsExactly(1L, 2L, 3L);
        assertThat(result.get().totalCost()).isEqualTo(20.0, within(1e-9));
    }

    @Test
    @DisplayName("edgePath는 실제 통과 간선이며 길이는 nodePath보다 정확히 1 작다")
    void edgePathMirrorsNodePath() {
        Dijkstra.Result result = Dijkstra
                .search(detourIsCheaper(), List.of(1L), List.of(3L), RoutingMode.SHORTEST).orElseThrow();

        assertThat(result.edgePath()).containsExactly(101L, 102L);
        assertThat(result.edgePath()).hasSize(result.nodePath().size() - 1);
    }

    /**
     * 평행 간선: 2와 3 사이에 계단(짧음)과 엘리베이터(김)가 동시에 존재한다.
     * 노드열은 두 경우 모두 [1,2,3]이라 <b>노드열만으로는 어느 쪽을 지났는지 알 수 없다.</b>
     */
    private static GraphSnapshot parallelStairAndElevator() {
        return GraphSnapshot.of(
                List.of(node(1, 37.5510, 126.9250, 1),
                        node(2, 37.5513, 126.9250, 1),
                        node(3, 37.5513, 126.9250, 5)),
                List.of(edge(101, 1, 2, 10, EdgeType.CORRIDOR, true),
                        edge(201, 2, 3, 16, EdgeType.STAIR, true),
                        edge(202, 2, 3, 20, EdgeType.ELEVATOR, true)));
    }

    @Test
    @DisplayName("평행 간선: 1→5층 SHORTEST는 계단 64초보다 짧은 엘리베이터 56초를 고른다")
    void parallelEdgesShortestPicksElevatorForFourFloors() {
        Dijkstra.Result result = Dijkstra
                .search(parallelStairAndElevator(), List.of(1L), List.of(3L), RoutingMode.SHORTEST)
                .orElseThrow();

        assertThat(result.nodePath()).containsExactly(1L, 2L, 3L);
        assertThat(result.edgePath()).containsExactly(101L, 202L);
        assertThat(result.totalCost()).isEqualTo(10 + 56 * 1.2, within(1e-9));
    }

    @Test
    @DisplayName("평행 간선: STAIR_AVOIDANCE는 엘리베이터(56초×1.2×0.8)로 갈리며 노드열은 동일하다")
    void parallelEdgesStairAvoidancePicksElevator() {
        Dijkstra.Result result = Dijkstra
                .search(parallelStairAndElevator(), List.of(1L), List.of(3L), RoutingMode.STAIR_AVOIDANCE)
                .orElseThrow();

        // 노드열이 같아도 통과 간선이 다르다 — edgePath를 완화 시점에 기록해야 하는 이유.
        assertThat(result.nodePath()).containsExactly(1L, 2L, 3L);
        assertThat(result.edgePath()).containsExactly(101L, 202L);
        assertThat(result.totalCost()).isEqualTo(10 + 56 * 1.2 * 0.8, within(1e-9));
    }

    /**
     * 다중 출발/도착: 건물 A의 두 입구(11·12)에서 건물 B의 두 입구(21·22)로.
     * 12 → 22 조합이 가장 싸다.
     */
    private static GraphSnapshot twoBuildingsWithTwoEntrancesEach() {
        return GraphSnapshot.of(
                List.of(node(1, 37.5510, 126.9250, 0, NodeType.SYMBOLIC, "A동"),
                        node(2, 37.5520, 126.9250, 0, NodeType.SYMBOLIC, "B동"),
                        child(11, 37.5511, 126.9250, 1, NodeType.ENTRANCE, "정문", 1L),
                        child(12, 37.5512, 126.9250, 1, NodeType.ENTRANCE, "후문", 1L),
                        child(21, 37.5518, 126.9250, 1, NodeType.ENTRANCE, "정문", 2L),
                        child(22, 37.5519, 126.9250, 1, NodeType.ENTRANCE, "후문", 2L),
                        node(50, 37.5515, 126.9250, 0)),
                List.of(edge(1001, 11, 50, 100, EdgeType.OUTDOOR_PATH, false),
                        edge(1002, 12, 50, 10, EdgeType.OUTDOOR_PATH, false),
                        edge(1003, 50, 21, 100, EdgeType.OUTDOOR_PATH, false),
                        edge(1004, 50, 22, 5, EdgeType.OUTDOOR_PATH, false)));
    }

    @Test
    @DisplayName("다중 출발·다중 도착에서 최적 입구 조합을 고르고 usedSource·usedTarget을 보고한다")
    void picksBestSourceAndTargetCombination() {
        Dijkstra.Result result = Dijkstra.search(twoBuildingsWithTwoEntrancesEach(),
                List.of(11L, 12L), List.of(21L, 22L), RoutingMode.SHORTEST).orElseThrow();

        assertThat(result.usedSource()).isEqualTo(12L);
        assertThat(result.usedTarget()).isEqualTo(22L);
        assertThat(result.nodePath()).containsExactly(12L, 50L, 22L);
        assertThat(result.totalCost()).isEqualTo(15.0, within(1e-9));
    }

    @Test
    @DisplayName("SYMBOLIC 노드는 그래프에 없어 출발 집합에서 무시된다")
    void symbolicSourcesAreIgnored() {
        GraphSnapshot graph = twoBuildingsWithTwoEntrancesEach();
        assertThat(graph.contains(1L)).isFalse();

        // SYMBOLIC id를 그대로 넘겨도 경로가 성립하지 않아야 한다(입구로 치환하는 책임은 RouteService).
        assertThat(Dijkstra.search(graph, List.of(1L), List.of(22L), RoutingMode.SHORTEST)).isEmpty();
    }

    @Test
    @DisplayName("연결되지 않은 노드가 목적지면 빈 결과다")
    void unreachableTargetYieldsEmpty() {
        GraphSnapshot graph = GraphSnapshot.of(
                List.of(node(1, 37.5510, 126.9250, 0),
                        node(2, 37.5513, 126.9250, 0),
                        node(99, 37.5600, 126.9300, 0)),
                List.of(edge(101, 1, 2, 10, EdgeType.OUTDOOR_PATH, false)));

        assertThat(Dijkstra.search(graph, List.of(1L), List.of(99L), RoutingMode.SHORTEST)).isEmpty();
    }

    @Test
    @DisplayName("출발과 도착이 같으면 비용 0, 노드 1개, 간선 0개")
    void sameSourceAndTarget() {
        Dijkstra.Result result = Dijkstra
                .search(detourIsCheaper(), List.of(2L), List.of(2L), RoutingMode.SHORTEST).orElseThrow();

        assertThat(result.nodePath()).containsExactly(2L);
        assertThat(result.edgePath()).isEmpty();
        assertThat(result.totalCost()).isZero();
    }

    @Test
    @DisplayName("단방향 간선은 역방향으로 통행할 수 없다")
    void oneWayEdgeIsNotTraversableBackwards() {
        GraphSnapshot graph = GraphSnapshot.of(
                List.of(node(1, 37.5510, 126.9250, 0), node(2, 37.5513, 126.9250, 0)),
                List.of(oneWay(101, 1, 2, 10, EdgeType.OUTDOOR_PATH, false)));

        assertThat(Dijkstra.search(graph, List.of(1L), List.of(2L), RoutingMode.SHORTEST)).isPresent();
        assertThat(Dijkstra.search(graph, List.of(2L), List.of(1L), RoutingMode.SHORTEST)).isEmpty();
    }

    @Test
    @DisplayName("모드에 따라 서로 다른 경로를 선택한다 (WeightPolicyTest와 짝)")
    void differentModesSelectDifferentRoutes() {
        // 1 → 3: 실외 지름길(30m) vs 실내 우회(40m)
        GraphSnapshot graph = GraphSnapshot.of(
                List.of(node(1, 37.5510, 126.9250, 1),
                        node(2, 37.5513, 126.9252, 1),
                        node(3, 37.5516, 126.9250, 1)),
                List.of(edge(101, 1, 3, 30, EdgeType.OUTDOOR_PATH, false),
                        edge(201, 1, 2, 20, EdgeType.CORRIDOR, true),
                        edge(202, 2, 3, 20, EdgeType.CORRIDOR, true)));

        Dijkstra.Result shortest = Dijkstra
                .search(graph, List.of(1L), List.of(3L), RoutingMode.SHORTEST).orElseThrow();
        Dijkstra.Result indoor = Dijkstra
                .search(graph, List.of(1L), List.of(3L), RoutingMode.INDOOR_PREFERRED).orElseThrow();

        assertThat(shortest.nodePath()).containsExactly(1L, 3L);
        // 실외 30 × 5.0 = 150 > 실내 40 → 실내 우회로 갈린다.
        assertThat(indoor.nodePath()).containsExactly(1L, 2L, 3L);
    }
}
