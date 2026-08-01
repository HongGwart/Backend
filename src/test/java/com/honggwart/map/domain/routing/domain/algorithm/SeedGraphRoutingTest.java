package com.honggwart.map.domain.routing.domain.algorithm;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

import java.util.List;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import com.honggwart.map.domain.node.dao.NodeRepository;
import com.honggwart.map.domain.node.domain.NodeType;
import com.honggwart.map.domain.routing.application.GraphRegistry;
import com.honggwart.map.domain.routing.domain.graph.GraphSnapshot;
import com.honggwart.map.domain.routing.domain.RoutingMode;
import com.honggwart.map.support.IntegrationTestSupport;

/**
 * 시드 그래프에서 모드별 경로가 <b>독립적으로 계산한 기댓값</b>과 일치하는지 검증한다.
 *
 * <p>여기 적힌 경로·비용은 구현을 보고 적은 것이 아니다. V2 시드를 만들 때 ROUTING.md §2
 * 배수표만 적용한 별도 Dijkstra로 먼저 계산해 두고, 그 결과가 나오도록 시드 가중치를 설계했다.
 * 따라서 이 테스트는 구현을 그대로 되읊는 것이 아니라 <b>독립적인 오라클과의 대조</b>다 —
 * 구현이 틀리면 여기서 갈린다.
 */
class SeedGraphRoutingTest extends IntegrationTestSupport {

    private static final long 공학관 = 1L;
    private static final long 본관 = 2L;
    private static final long 학생회관 = 3L;
    private static final long 공학관_101호 = 103L;
    private static final long 공학관_501호 = 101L;
    private static final long 학생회관_카페 = 201L;

    @Autowired
    private GraphRegistry graphRegistry;

    @Autowired
    private NodeRepository nodeRepository;

    private Dijkstra.Result route(long from, long to, RoutingMode mode) {
        GraphSnapshot graph = graphRegistry.snapshot();
        return Dijkstra.search(graph, sources(from), sources(to), mode).orElseThrow();
    }

    /** SYMBOLIC이면 ENTRANCE 자손들로, 아니면 자기 자신으로 (ROUTING.md §4). */
    private List<Long> sources(long nodeId) {
        var node = nodeRepository.findById(nodeId).orElseThrow();
        if (node.getNodeType() != NodeType.SYMBOLIC) {
            return List.of(nodeId);
        }
        return nodeRepository.findEntranceDescendants(nodeId).stream()
                .map(com.honggwart.map.domain.node.domain.Node::getId)
                .toList();
    }

    @Test
    @DisplayName("공학관 101호 → 501호: SHORTEST는 계단(61.2)")
    void shortestUsesStairsWithinBuilding() {
        Dijkstra.Result result = route(공학관_101호, 공학관_501호, RoutingMode.SHORTEST);

        assertThat(result.nodePath()).containsExactly(103L, 401L, 411L, 414L, 412L, 413L, 431L, 101L);
        assertThat(result.totalCost()).isEqualTo(61.2, within(1e-6));
    }

    @Test
    @DisplayName("공학관 101호 → 501호: STAIR_AVOIDANCE는 엘리베이터로 갈린다(58.0)")
    void stairAvoidanceSwitchesToElevator() {
        Dijkstra.Result result = route(공학관_101호, 공학관_501호, RoutingMode.STAIR_AVOIDANCE);

        assertThat(result.nodePath()).containsExactly(103L, 401L, 411L, 413L, 431L, 101L);
        assertThat(result.totalCost()).isEqualTo(58.0, within(1e-6));
    }

    @Test
    @DisplayName("SHORTEST와 INDOOR_PREFERRED가 완전히 같은 경로를 낼 수 있다 (병합 금지 근거)")
    void shortestAndIndoorPreferredCanCoincide() {
        Dijkstra.Result shortest = route(공학관_101호, 공학관_501호, RoutingMode.SHORTEST);
        Dijkstra.Result indoor = route(공학관_101호, 공학관_501호, RoutingMode.INDOOR_PREFERRED);

        // 동일해도 API.md §2에 따라 별도 후보로 남겨야 한다 — 클라이언트가 모드 라벨을 붙여야 하므로.
        assertThat(indoor.nodePath()).isEqualTo(shortest.nodePath());
        assertThat(indoor.edgePath()).isEqualTo(shortest.edgePath());
    }

    @Test
    @DisplayName("공학관 101호 → 학생회관 카페: SHORTEST는 실외(177)")
    void shortestGoesOutdoorsBetweenBuildings() {
        Dijkstra.Result result = route(공학관_101호, 학생회관_카페, RoutingMode.SHORTEST);

        assertThat(result.nodePath()).containsExactly(103L, 401L, 12L, 307L, 309L, 305L, 31L, 601L, 201L);
        assertThat(result.totalCost()).isEqualTo(177.0, within(1e-6));
    }

    @Test
    @DisplayName("공학관 101호 → 학생회관 카페: INDOOR_PREFERRED는 실내 연결통로(185)")
    void indoorPreferredTakesCoveredWalkway() {
        Dijkstra.Result result = route(공학관_101호, 학생회관_카페, RoutingMode.INDOOR_PREFERRED);

        // 실외가 더 짧지만(177) ×5.0이 걸려 553이 되므로 실내 우회(185)가 이긴다.
        assertThat(result.nodePath()).containsExactly(103L, 401L, 601L, 201L);
        assertThat(result.totalCost()).isEqualTo(185.0, within(1e-6));
    }

    @Test
    @DisplayName("다중 입구: 공학관 → 학생회관은 SHORTEST에서 후문(12)을 고른다")
    void multiEntrancePicksBackGateForShortest() {
        Dijkstra.Result result = route(공학관, 학생회관, RoutingMode.SHORTEST);

        assertThat(result.usedSource()).isEqualTo(12L);
        assertThat(result.usedTarget()).isEqualTo(31L);
        assertThat(result.totalCost()).isEqualTo(94.0, within(1e-6));
    }

    @Test
    @DisplayName("모드에 따라 usedSource가 갈린다 — INDOOR_PREFERRED는 정문(11)")
    void usedSourceDiffersByMode() {
        Dijkstra.Result shortest = route(공학관, 학생회관, RoutingMode.SHORTEST);
        Dijkstra.Result indoor = route(공학관, 학생회관, RoutingMode.INDOOR_PREFERRED);

        // ROUTING.md §6: from/to의 entranceLabel·nodeId는 후보별로 독립이며 공유하지 않는다.
        assertThat(shortest.usedSource()).isEqualTo(12L);
        assertThat(indoor.usedSource()).isEqualTo(11L);
    }

    @Test
    @DisplayName("공학관 → 본관은 3층 연결통로(13 → 23)를 쓴다")
    void buildingToBuildingUsesSkyBridge() {
        Dijkstra.Result result = route(공학관, 본관, RoutingMode.SHORTEST);

        assertThat(result.usedSource()).isEqualTo(13L);
        assertThat(result.usedTarget()).isEqualTo(23L);
        assertThat(result.totalCost()).isEqualTo(67.0, within(1e-6));
    }

    @Test
    @DisplayName("edgePath가 평행 간선 중 실제로 지난 쪽을 가리킨다 (계단 vs 엘리베이터)")
    void edgePathDistinguishesParallelEdges() {
        GraphSnapshot graph = graphRegistry.snapshot();

        Dijkstra.Result stairs = route(공학관_101호, 공학관_501호, RoutingMode.SHORTEST);
        Dijkstra.Result elevator = route(공학관_101호, 공학관_501호, RoutingMode.STAIR_AVOIDANCE);

        assertThat(stairs.edgePath())
                .allSatisfy(id -> assertThat(graph.edge(id)).isNotNull())
                .anySatisfy(id -> assertThat(graph.edge(id).edgeType())
                        .isEqualTo(com.honggwart.map.domain.graph.domain.EdgeType.STAIR));
        assertThat(elevator.edgePath())
                .anySatisfy(id -> assertThat(graph.edge(id).edgeType())
                        .isEqualTo(com.honggwart.map.domain.graph.domain.EdgeType.ELEVATOR));
    }
}
