package com.honggwart.map.domain.graph.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import com.honggwart.map.domain.node.domain.Node;
import com.honggwart.map.domain.node.dao.NodeRepository;
import com.honggwart.map.domain.node.domain.NodeType;
import com.honggwart.map.domain.graph.dao.EdgeRepository;
import com.honggwart.map.support.DataJpaTestSupport;

import jakarta.persistence.EntityManager;

/**
 * Edge 매핑 및 층 간 이동 모델링 검증 (DATA_MODEL.md §3.1 · "검증 &gt; 단위 테스트").
 */
class GraphPersistenceTest extends DataJpaTestSupport {

    @Autowired
    private EdgeRepository edgeRepository;

    @Autowired
    private NodeRepository nodeRepository;

    @Autowired
    private EntityManager entityManager;

    private Node saveVerticalLink(int floor) {
        return nodeRepository.save(Node.builder()
                .lat(37.5511).lng(126.9253).floor(floor)
                .nodeType(NodeType.VERTICAL_LINK).searchable(false)
                .build());
    }

    @Test
    @DisplayName("Edge 저장 후 from_node_id로 조회된다")
    void savesAndFindsEdgeByFromNode() {
        Node a = saveVerticalLink(1);
        Node b = saveVerticalLink(2);
        edgeRepository.save(Edge.builder()
                .fromNode(a).toNode(b).weight(4.5)
                .edgeType(EdgeType.STAIR).indoor(true).bidirectional(true)
                .build());
        entityManager.flush();
        entityManager.clear();

        assertThat(edgeRepository.findAllByFromNodeId(a.getId()))
                .singleElement()
                .satisfies(edge -> {
                    assertThat(edge.getEdgeType()).isEqualTo(EdgeType.STAIR);
                    assertThat(edge.isIndoor()).isTrue();
                    assertThat(edge.getWeight()).isEqualTo(4.5);
                });
    }

    @Test
    @DisplayName("VERTICAL_LINK 3층 체인 + ELEVATOR 1개 시나리오 (DATA_MODEL.md §3.1)")
    void modelsVerticalLinkChainWithElevator() {
        Node f1 = saveVerticalLink(1);
        Node f2 = saveVerticalLink(2);
        Node f3 = saveVerticalLink(3);

        edgeRepository.save(Edge.builder().fromNode(f1).toNode(f2).weight(4.5)
                .edgeType(EdgeType.STAIR).indoor(true).bidirectional(true).build());
        edgeRepository.save(Edge.builder().fromNode(f2).toNode(f3).weight(4.5)
                .edgeType(EdgeType.STAIR).indoor(true).bidirectional(true).build());
        // 엘리베이터는 여러 층을 직접 잇는다. 같은 위치의 VERTICAL_LINK를 계단과 공유한다.
        edgeRepository.save(Edge.builder().fromNode(f1).toNode(f3).weight(8.0)
                .edgeType(EdgeType.ELEVATOR).indoor(true).bidirectional(true).build());
        entityManager.flush();
        entityManager.clear();

        assertThat(edgeRepository.findAllByFromNodeId(f1.getId()))
                .hasSize(2)
                .extracting(Edge::getEdgeType)
                .containsExactlyInAnyOrder(EdgeType.STAIR, EdgeType.ELEVATOR);
    }

    @Test
    @DisplayName("is_indoor는 edge_type과 독립이다 — 옥외 계단이 표현된다")
    void indoorFlagIsOrthogonalToEdgeType() {
        Node a = saveVerticalLink(0);
        Node b = saveVerticalLink(1);
        edgeRepository.save(Edge.builder()
                .fromNode(a).toNode(b).weight(6.0)
                .edgeType(EdgeType.STAIR).indoor(false).bidirectional(true)
                .build());
        entityManager.flush();
        entityManager.clear();

        Edge outdoorStair = edgeRepository.findAllByFromNodeId(a.getId()).getFirst();
        // STAIR인데 실외다. edge_type으로 실내 여부를 추론하면 이 케이스를 오분류한다.
        assertThat(outdoorStair.getEdgeType()).isEqualTo(EdgeType.STAIR);
        assertThat(outdoorStair.isIndoor()).isFalse();
        assertThat(outdoorStair.isVerticalTransport()).isTrue();
    }

    @Test
    @DisplayName("간선 properties JSONB에 roadName·crosswalk가 보존된다")
    void roundTripsEdgeProperties() {
        Node a = saveVerticalLink(0);
        Node b = saveVerticalLink(0);
        edgeRepository.save(Edge.builder()
                .fromNode(a).toNode(b).weight(53)
                .edgeType(EdgeType.OUTDOOR_PATH).indoor(false).bidirectional(true)
                .properties(Map.of("roadName", "와우산로", "crosswalk", true))
                .build());
        entityManager.flush();
        entityManager.clear();

        Map<String, Object> properties = edgeRepository.findAllByFromNodeId(a.getId())
                .getFirst().getProperties();
        assertThat(properties).containsEntry("roadName", "와우산로");
        assertThat(properties).containsEntry("crosswalk", true);
    }

    @Test
    @DisplayName("findAllWithNodes는 양 끝 노드를 함께 가져와 N+1을 피한다")
    void fetchesEdgesWithBothNodes() {
        Node a = saveVerticalLink(1);
        Node b = saveVerticalLink(2);
        edgeRepository.save(Edge.builder().fromNode(a).toNode(b).weight(4.5)
                .edgeType(EdgeType.STAIR).indoor(true).bidirectional(true).build());
        entityManager.flush();
        entityManager.clear();

        assertThat(edgeRepository.findAllWithNodes())
                .isNotEmpty()
                .allSatisfy(edge -> {
                    // 프록시가 아니라 실제 값이 채워져 있어야 한다.
                    assertThat(edge.getFromNode().getFloor()).isNotNull();
                    assertThat(edge.getToNode().getFloor()).isNotNull();
                });
    }
}
