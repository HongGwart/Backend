package com.honggwart.map.domain.routing.application;

import static com.honggwart.map.helper.GraphFixtures.edge;
import static com.honggwart.map.helper.GraphFixtures.node;
import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import com.honggwart.map.domain.graph.domain.EdgeType;
import com.honggwart.map.domain.node.domain.NodeType;
import com.honggwart.map.domain.routing.domain.algorithm.Dijkstra;
import com.honggwart.map.domain.routing.domain.RoutingMode;
import com.honggwart.map.support.IntegrationTestSupport;
import com.honggwart.map.domain.routing.domain.graph.EdgeRef;
import com.honggwart.map.domain.routing.domain.graph.GraphSnapshot;
import com.honggwart.map.domain.routing.domain.instruction.StepExtractor;

/**
 * 시드 그래프 적재 검증 (ROUTING.md "검증 &gt; SymbolicNodeTest").
 *
 * <p>여기서 확인하는 불변식이 깨지면 증상이 "경로가 좀 이상하다" 수준으로만 나타나
 * 원인 추적이 매우 어렵다. 그래서 경로 결과가 아니라 <b>그래프 구조 자체</b>를 직접 검사한다.
 */
class GraphLoadingTest extends IntegrationTestSupport {

    private static final long 공학관 = 1L;
    private static final long 정문 = 11L;
    private static final long 후문 = 12L;
    private static final long 교외상점 = 203L;

    @Autowired
    private GraphRegistry graphRegistry;

    @Test
    @DisplayName("SYMBOLIC 노드는 인접 리스트에 존재하지 않는다")
    void symbolicNodesAreNotLoaded() {
        GraphSnapshot graph = graphRegistry.snapshot();

        assertThat(graph.contains(공학관)).isFalse();
        assertThat(graph.neighbors(공학관)).isEmpty();
        assertThat(graph.nodeIds())
                .allSatisfy(id -> assertThat(graph.node(id).nodeType()).isNotEqualTo(NodeType.SYMBOLIC));
    }

    @Test
    @DisplayName("공학관 SYMBOLIC을 관통하는 정문 → 후문 0비용 경로가 생기지 않는다")
    void noZeroCostPathThroughSymbolicNode() {
        GraphSnapshot graph = graphRegistry.snapshot();

        Dijkstra.Result result = Dijkstra
                .search(graph, List.of(정문), List.of(후문), RoutingMode.SHORTEST).orElseThrow();

        // 상징 노드를 관통했다면 비용이 0에 가까웠을 것이다. 실제 간선을 따라 돌아야 한다.
        assertThat(result.totalCost()).isGreaterThan(0.0);
        assertThat(result.nodePath()).doesNotContain(공학관);
        assertThat(result.nodePath()).hasSizeGreaterThan(2);
    }

    @Test
    @DisplayName("간선이 없는 교외 상점은 적재되지만 이웃이 없다")
    void offCampusShopIsLoadedButIsolated() {
        GraphSnapshot graph = graphRegistry.snapshot();

        assertThat(graph.contains(교외상점)).isTrue();
        assertThat(graph.neighbors(교외상점)).isEmpty();
        assertThat(Dijkstra.search(graph, List.of(정문), List.of(교외상점), RoutingMode.SHORTEST)).isEmpty();
    }

    @Test
    @DisplayName("양방향 간선은 양쪽 인접 리스트에 모두 등록된다")
    void bidirectionalEdgesRegisteredBothWays() {
        GraphSnapshot graph = graphRegistry.snapshot();

        // 정문(11) ↔ 301 실외 보행로
        assertThat(graph.neighbors(정문)).anyMatch(e -> e.toNodeId() == 301L);
        assertThat(graph.neighbors(301L)).anyMatch(e -> e.toNodeId() == 정문);
    }

    @Test
    @DisplayName("평행 간선(계단·엘리베이터)이 둘 다 적재된다")
    void parallelEdgesBothLoaded() {
        GraphSnapshot graph = graphRegistry.snapshot();

        // 공학관 1층 VL(411) → 3층 VL(414): STAIR와 ELEVATOR가 동시에 존재한다.
        List<EdgeRef> toFloor3 = graph.neighbors(411L).stream()
                .filter(e -> e.toNodeId() == 414L)
                .toList();
        assertThat(toFloor3).hasSize(2)
                .extracting(EdgeRef::edgeType)
                .containsExactlyInAnyOrder(EdgeType.STAIR, EdgeType.ELEVATOR);
    }

    @Test
    @DisplayName("간선 properties(roadName·corridorName)가 그래프까지 전달된다")
    void edgePropertiesReachTheGraph() {
        GraphSnapshot graph = graphRegistry.snapshot();

        // StepExtractor가 step.road를 채울 때 이 값을 읽는다.
        assertThat(graph.neighbors(정문))
                .filteredOn(e -> e.toNodeId() == 301L)
                .singleElement()
                .satisfies(e -> assertThat(e.properties()).containsEntry("roadName", "와우산로"));
    }

    @Test
    @DisplayName("reload()는 그래프를 다시 만들고 규모가 유지된다")
    void reloadRebuildsGraph() {
        int before = graphRegistry.snapshot().nodeCount();
        int edgesBefore = graphRegistry.snapshot().edgeCount();

        graphRegistry.reload();

        assertThat(graphRegistry.snapshot().nodeCount()).isEqualTo(before);
        assertThat(graphRegistry.snapshot().edgeCount()).isEqualTo(edgesBefore);
    }

    @Test
    @DisplayName("스냅샷 생성 단계에서 SYMBOLIC에 붙은 간선을 버린다 (이중 방어)")
    void snapshotDropsEdgesTouchingSymbolicNodes() {
        // 리포지토리 조회가 SYMBOLIC을 걸러도, 관리자 API가 그런 간선을 만들 수 있다.
        // GraphSnapshot.of가 한 번 더 막는지 직접 확인한다.
        GraphSnapshot graph = GraphSnapshot.of(
                List.of(node(1, 37.5510, 126.9250, 0, NodeType.SYMBOLIC, "공학관"),
                        node(11, 37.5511, 126.9250, 1),
                        node(12, 37.5512, 126.9250, 1)),
                List.of(edge(9001, 11, 1, 0, EdgeType.DOOR, true),
                        edge(9002, 1, 12, 0, EdgeType.DOOR, true),
                        edge(9003, 11, 12, 50, EdgeType.OUTDOOR_PATH, false)));

        assertThat(graph.contains(1L)).isFalse();
        assertThat(graph.edgeCount()).isEqualTo(1);
        assertThat(graph.neighbors(11L)).singleElement()
                .satisfies(e -> assertThat(e.toNodeId()).isEqualTo(12L));
    }

    @Test
    @DisplayName("빈 스냅샷은 안전하게 조회된다")
    void emptySnapshotIsSafe() {
        GraphSnapshot empty = GraphSnapshot.empty();

        assertThat(empty.neighbors(1L)).isEmpty();
        assertThat(empty.node(1L)).isNull();
        assertThat(empty.contains(1L)).isFalse();
        assertThat(Dijkstra.search(empty, List.of(1L), List.of(2L), RoutingMode.SHORTEST)).isEmpty();
    }

    @Test
    @DisplayName("노드 properties(landmark 등)가 그래프까지 전달된다")
    void nodePropertiesReachTheGraph() {
        Map<String, Object> properties = graphRegistry.snapshot().node(320L).properties();

        assertThat(properties).containsEntry("landmark", true);
    }
}
