package com.honggwart.map.domain.node.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;

import com.honggwart.map.domain.node.dao.NodeAliasRepository;
import com.honggwart.map.domain.node.dao.NodeRepository;
import com.honggwart.map.support.DataJpaTestSupport;

import jakarta.persistence.EntityManager;

/**
 * Node/NodeAlias 매핑 검증 (DATA_MODEL.md "검증 &gt; 단위 테스트").
 */
class NodePersistenceTest extends DataJpaTestSupport {

    @Autowired
    private NodeRepository nodeRepository;

    @Autowired
    private NodeAliasRepository nodeAliasRepository;

    @Autowired
    private EntityManager entityManager;

    private Node saveBuilding(String name) {
        return nodeRepository.save(Node.builder()
                .name(name).lat(37.5511).lng(126.9253).floor(0)
                .nodeType(NodeType.SYMBOLIC).searchable(true)
                .build());
    }

    @Test
    @DisplayName("SYMBOLIC 노드 + ENTRANCE 자식 3개 + 강의실 1개를 저장하고 자식으로 재조회한다")
    void savesSymbolicNodeWithChildren() {
        Node building = saveBuilding("공학관");

        nodeRepository.save(Node.builder().name("정문").lat(37.5510).lng(126.9250).floor(1)
                .parentNode(building).nodeType(NodeType.ENTRANCE).searchable(false)
                .properties(Map.of("isPrimary", true)).build());
        nodeRepository.save(Node.builder().name("후문").lat(37.5510).lng(126.9257).floor(1)
                .parentNode(building).nodeType(NodeType.ENTRANCE).searchable(false)
                .properties(Map.of("isPrimary", false)).build());
        nodeRepository.save(Node.builder().name("3층 연결통로").lat(37.5514).lng(126.9253).floor(3)
                .parentNode(building).nodeType(NodeType.ENTRANCE).searchable(false)
                .properties(Map.of("isPrimary", false)).build());
        nodeRepository.save(Node.builder().name("공학관 501호").lat(37.5510).lng(126.9255).floor(5)
                .parentNode(building).nodeType(NodeType.POI).searchable(true).roomNumber("501")
                .build());
        entityManager.flush();
        entityManager.clear();

        List<Node> children = nodeRepository.findAllByParentNodeId(building.getId());
        assertThat(children).hasSize(4);

        List<Node> entrances = nodeRepository
                .findAllByParentNodeIdAndNodeType(building.getId(), NodeType.ENTRANCE);
        assertThat(entrances).hasSize(3)
                .extracting(Node::getName)
                .containsExactlyInAnyOrder("정문", "후문", "3층 연결통로");
    }

    @Test
    @DisplayName("searchable=false인 WAYPOINT는 name·display_name이 NULL로 남는다")
    void waypointKeepsNullNames() {
        Node waypoint = nodeRepository.save(Node.builder()
                .lat(37.5511).lng(126.9250).floor(0)
                .nodeType(NodeType.WAYPOINT).searchable(false)
                .build());
        entityManager.flush();
        entityManager.clear();

        Node found = nodeRepository.findById(waypoint.getId()).orElseThrow();
        assertThat(found.getName()).isNull();
        assertThat(found.getDisplayName()).isNull();
        assertThat(found.isSearchable()).isFalse();
    }

    @Test
    @DisplayName("display_name 파생: room_number가 있으면 '{parent.name} {room}호'")
    void derivesDisplayNameFromParentAndRoomNumber() {
        Node building = saveBuilding("공학관");
        Node room = nodeRepository.save(Node.builder()
                .name("전자공학과 사무실").lat(37.5510).lng(126.9255).floor(5)
                .parentNode(building).nodeType(NodeType.POI).searchable(true).roomNumber("501")
                .build());
        entityManager.flush();
        entityManager.clear();

        // name과 무관하게 규칙이 이긴다 — 파생 컬럼이므로.
        assertThat(nodeRepository.findById(room.getId()).orElseThrow().getDisplayName())
                .isEqualTo("공학관 501호");
    }

    @Test
    @DisplayName("display_name 파생: room_number가 없으면 name과 같다")
    void derivesDisplayNameFromNameWhenNoRoomNumber() {
        Node building = saveBuilding("본관");
        entityManager.flush();
        entityManager.clear();

        assertThat(nodeRepository.findById(building.getId()).orElseThrow().getDisplayName())
                .isEqualTo("본관");
    }

    @Test
    @DisplayName("JSONB properties에 임의 키-값을 저장하고 그대로 읽는다")
    void roundTripsJsonbProperties() {
        Node node = nodeRepository.save(Node.builder()
                .name("정문").lat(37.5510).lng(126.9250).floor(1)
                .nodeType(NodeType.ENTRANCE).searchable(false)
                .properties(Map.of("isPrimary", true, "accessibility", "RAMP", "landmark", 3))
                .build());
        entityManager.flush();
        entityManager.clear();

        Map<String, Object> properties = nodeRepository.findById(node.getId()).orElseThrow().getProperties();
        assertThat(properties).containsEntry("isPrimary", true);
        assertThat(properties).containsEntry("accessibility", "RAMP");
        assertThat(properties).containsEntry("landmark", 3);
    }

    @Test
    @DisplayName("NodeAlias 2개가 저장되고 node_id로 조회된다")
    void savesMultipleAliases() {
        Node building = saveBuilding("공학관");
        nodeAliasRepository.save(NodeAlias.builder().node(building).alias("T동").build());
        nodeAliasRepository.save(NodeAlias.builder().node(building).alias("T").build());
        entityManager.flush();
        entityManager.clear();

        assertThat(nodeAliasRepository.findAllByNodeId(building.getId()))
                .extracting(NodeAlias::getAlias)
                .containsExactlyInAnyOrder("T동", "T");
    }

    @Test
    @DisplayName("UNIQUE(node_id, alias) 위반 시 예외가 발생한다")
    void rejectsDuplicateAlias() {
        Node building = saveBuilding("공학관");
        nodeAliasRepository.saveAndFlush(NodeAlias.builder().node(building).alias("T동").build());

        NodeAlias duplicate = NodeAlias.builder().node(building).alias("T동").build();

        // 리포지토리를 거쳐야 Spring의 예외 변환이 적용된다. EntityManager.flush()를 직접
        // 부르면 변환 경계를 지나지 않아 Hibernate의 ConstraintViolationException이 그대로 나온다.
        assertThatThrownBy(() -> nodeAliasRepository.saveAndFlush(duplicate))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    @DisplayName("findAllTraversable은 SYMBOLIC 노드를 제외한다")
    void traversableQueryExcludesSymbolic() {
        Node building = saveBuilding("공학관");
        nodeRepository.save(Node.builder().name("정문").lat(37.5510).lng(126.9250).floor(1)
                .parentNode(building).nodeType(NodeType.ENTRANCE).searchable(false).build());
        entityManager.flush();
        entityManager.clear();

        assertThat(nodeRepository.findAllTraversable())
                .as("SYMBOLIC을 적재하면 상징 노드를 관통하는 0비용 경로가 생긴다")
                .noneMatch(node -> node.getNodeType() == NodeType.SYMBOLIC)
                .isNotEmpty();
    }

    @Test
    @DisplayName("ENTRANCE 자손을 재귀로 찾는다 — 중간 계층이 끼어도 누락하지 않는다")
    void findsEntranceDescendantsRecursively() {
        Node building = saveBuilding("공학관");
        // 건물 → 층(중간 계층) → 출입구. 직계 자식만 보면 이 출입구를 놓친다.
        Node floorNode = nodeRepository.save(Node.builder()
                .name("공학관 3층").lat(37.5511).lng(126.9253).floor(3)
                .parentNode(building).nodeType(NodeType.SYMBOLIC).searchable(false).build());
        nodeRepository.save(Node.builder().name("3층 연결통로").lat(37.5514).lng(126.9253).floor(3)
                .parentNode(floorNode).nodeType(NodeType.ENTRANCE).searchable(false).build());
        nodeRepository.save(Node.builder().name("정문").lat(37.5510).lng(126.9250).floor(1)
                .parentNode(building).nodeType(NodeType.ENTRANCE).searchable(false).build());
        entityManager.flush();
        entityManager.clear();

        assertThat(nodeRepository.findEntranceDescendants(building.getId()))
                .extracting(Node::getName)
                .containsExactlyInAnyOrder("정문", "3층 연결통로");
    }
}
