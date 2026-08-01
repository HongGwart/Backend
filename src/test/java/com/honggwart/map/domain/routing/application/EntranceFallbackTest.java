package com.honggwart.map.domain.routing.application;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Set;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import com.honggwart.map.domain.graph.domain.Edge;
import com.honggwart.map.domain.graph.dao.EdgeRepository;
import com.honggwart.map.domain.graph.domain.EdgeType;
import com.honggwart.map.domain.node.domain.Node;
import com.honggwart.map.domain.node.dao.NodeRepository;
import com.honggwart.map.domain.node.domain.NodeType;
import com.honggwart.map.support.IntegrationTestSupport;
import com.honggwart.map.domain.routing.domain.RouteResult;
import com.honggwart.map.domain.routing.domain.RoutingMode;

/**
 * ENTRANCE 자손이 없는 SYMBOLIC 노드의 폴백 검증 (ROUTING.md §4 · SymbolicNodeTest).
 *
 * <p>시드의 건물은 모두 출입구를 갖고 있어 이 분기가 한 번도 실행되지 않는다. 그래서 이 테스트만
 * 임시 데이터를 직접 만든다.
 *
 * <p><b>롤백에 기대지 않고 명시적으로 정리한다.</b> {@code @Transactional}로 롤백시키면 DB는
 * 되돌아가지만 {@link GraphRegistry}가 들고 있는 스냅샷에는 임시 노드가 그대로 남아, 같은 컨텍스트를
 * 공유하는 다른 테스트가 유령 노드를 보게 된다. 인메모리 캐시는 트랜잭션을 따라 되돌아가지 않는다.
 */
class EntranceFallbackTest extends IntegrationTestSupport {

    private static final long 학생회관_카페 = 201L;
    /** 시드의 실외 보행 노드 — 임시 건물을 그래프에 이어 붙일 지점. */
    private static final long 실외노드_301 = 301L;

    @Autowired
    private RouteService routeService;

    @Autowired
    private NodeRepository nodeRepository;

    @Autowired
    private EdgeRepository edgeRepository;

    @Autowired
    private GraphRegistry graphRegistry;

    @Test
    @DisplayName("ENTRANCE 자손이 없으면 SYMBOLIC이 아닌 자손 전체로 폴백한다")
    void fallsBackToNonSymbolicDescendants() {
        Node building = null;
        Node room = null;
        Edge link = null;
        try {
            // 출입구가 하나도 없는 건물 + 그 안의 강의실 하나.
            building = nodeRepository.save(Node.builder()
                    .name("임시동").lat(37.55115).lng(126.92495).floor(0)
                    .nodeType(NodeType.SYMBOLIC).searchable(true).build());
            room = nodeRepository.save(Node.builder()
                    .name("임시동 101호").lat(37.55112).lng(126.92496).floor(1)
                    .parentNode(building).nodeType(NodeType.POI).searchable(true).roomNumber("101")
                    .build());
            link = edgeRepository.save(Edge.builder()
                    .fromNode(room).toNode(nodeRepository.findById(실외노드_301).orElseThrow())
                    .weight(15).edgeType(EdgeType.OUTDOOR_PATH).indoor(false).bidirectional(true)
                    .build());
            graphRegistry.reload();

            List<RouteResult> routes = routeService
                    .route(building.getId(), 학생회관_카페, Set.of(RoutingMode.SHORTEST));

            assertThat(routes).hasSize(1);
            RouteResult.Endpoint from = routes.getFirst().from();
            // 출입구가 없으므로 강의실 자체가 출발 후보가 된다.
            assertThat(from.usedNodeId()).isEqualTo(room.getId());
            // 출입구가 아니므로 이름은 담기지 않고, 다중 입구도 아니다.
            assertThat(from.entranceName()).isNull();
            assertThat(from.multiEntrance()).isFalse();
        } finally {
            if (link != null) {
                edgeRepository.deleteById(link.getId());
            }
            if (room != null) {
                nodeRepository.deleteById(room.getId());
            }
            if (building != null) {
                nodeRepository.deleteById(building.getId());
            }
            // DB를 되돌린 뒤 그래프도 반드시 되돌린다 — 캐시는 롤백을 따라오지 않는다.
            graphRegistry.reload();
        }
    }

    @Test
    @DisplayName("정리 후 그래프가 원래 규모로 복구된다")
    void graphRestoredAfterCleanup() {
        int nodeCount = graphRegistry.snapshot().nodeCount();
        graphRegistry.reload();

        assertThat(graphRegistry.snapshot().nodeCount()).isEqualTo(nodeCount);
        assertThat(graphRegistry.snapshot().node(실외노드_301)).isNotNull();
    }
}
