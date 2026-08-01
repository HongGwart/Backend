package com.honggwart.map.domain.facility.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import com.honggwart.map.domain.node.domain.Node;
import com.honggwart.map.domain.node.dao.NodeRepository;
import com.honggwart.map.domain.node.domain.NodeType;
import com.honggwart.map.domain.facility.dao.FacilityRepository;
import com.honggwart.map.support.DataJpaTestSupport;

import jakarta.persistence.EntityManager;

/**
 * Facility 매핑 검증 (DATA_MODEL.md "검증 &gt; 단위 테스트").
 */
class FacilityPersistenceTest extends DataJpaTestSupport {

    @Autowired
    private FacilityRepository facilityRepository;

    @Autowired
    private NodeRepository nodeRepository;

    @Autowired
    private EntityManager entityManager;

    private Node savePoi(String name) {
        return nodeRepository.save(Node.builder()
                .name(name).lat(37.5517).lng(126.9265).floor(1)
                .nodeType(NodeType.POI).searchable(true)
                .build());
    }

    @Test
    @DisplayName("Facility 저장 후 node_id로 조회된다")
    void savesAndFindsByNodeId() {
        Node node = savePoi("학생회관 카페");
        facilityRepository.save(Facility.builder()
                .node(node).category("CAFE").onCampus(true).build());
        entityManager.flush();
        entityManager.clear();

        Facility found = facilityRepository.findByNodeId(node.getId()).orElseThrow();
        assertThat(found.getCategory()).isEqualTo("CAFE");
        assertThat(found.isOnCampus()).isTrue();
    }

    @Test
    @DisplayName("on_campus=false인 교외 상점이 정상 저장된다")
    void savesOffCampusShop() {
        Node node = savePoi("홍대돈까스");
        facilityRepository.save(Facility.builder()
                .node(node).category("RESTAURANT").onCampus(false)
                .properties(Map.of("address", "서울 마포구 와우산로"))
                .build());
        entityManager.flush();
        entityManager.clear();

        Facility found = facilityRepository.findByNodeId(node.getId()).orElseThrow();
        assertThat(found.isOnCampus()).isFalse();
        assertThat(found.getProperties()).containsEntry("address", "서울 마포구 와우산로");
    }

    @Test
    @DisplayName("노드를 삭제하면 ON DELETE CASCADE로 facility 행도 함께 사라진다")
    void cascadesOnNodeDeletion() {
        Node node = savePoi("학생회관 편의점");
        facilityRepository.save(Facility.builder()
                .node(node).category("CONVENIENCE_STORE").onCampus(true).build());
        entityManager.flush();

        Long nodeId = node.getId();
        // CASCADE는 DB 제약이므로 네이티브 삭제로 확인한다. JPA를 거치면 영속성 컨텍스트가
        // 먼저 개입해 정작 검증하려는 DB 동작이 가려진다.
        entityManager.createNativeQuery("DELETE FROM node WHERE id = :id")
                .setParameter("id", nodeId)
                .executeUpdate();
        entityManager.flush();
        entityManager.clear();

        assertThat(facilityRepository.findByNodeId(nodeId)).isEmpty();
    }

    @Test
    @DisplayName("category는 값 집합 미확정이라 임의 문자열을 받는다")
    void categoryAcceptsUndecidedValueSet() {
        Node node = savePoi("무인 프린터");
        facilityRepository.save(Facility.builder()
                .node(node).category("PRINTER").onCampus(true).build());
        entityManager.flush();
        entityManager.clear();

        // Java enum으로 굳혔다면 여기서 컴파일조차 되지 않았을 값이다(SPEC_ALIGNMENT.md §5-5).
        assertThat(facilityRepository.findByNodeId(node.getId()).orElseThrow().getCategory())
                .isEqualTo("PRINTER");
    }
}
