package com.honggwart.map.domain.node.dao;

import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import com.honggwart.map.domain.node.domain.Node;
import com.honggwart.map.domain.node.domain.NodeType;
import java.util.Optional;
import java.util.UUID;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.Lock;

public interface NodeRepository extends JpaRepository<Node, Long> {
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select n from Node n where n.id = :id")
    Optional<Node> findLockedById(Long id);

    /**
     * 상징 노드의 자식 조회. {@code Node}가 자식 컬렉션을 매핑하지 않으므로
     * 포함 관계 탐색은 전부 이 메서드를 거친다(DATA_MODEL.md §3.2).
     */
    List<Node> findAllByParentNodeId(Long parentNodeId);

    /** 출발/도착 노드 집합 산출용 — SYMBOLIC 노드의 ENTRANCE 자식들(ROUTING.md §4). */
    List<Node> findAllByParentNodeIdAndNodeType(Long parentNodeId, NodeType nodeType);

    /** 색인 대상. SEARCH.md §2에 따라 전체 재색인도 이 조건을 반드시 건다. */
    List<Node> findAllBySearchableTrue();

    /** 상징 노드 목록. 그래프 적재 시 이름 해석용 메타데이터로만 쓴다(통행 대상 아님). */
    List<Node> findAllByNodeType(NodeType nodeType);

    List<Node> findAllByLayerIdOrderById(Long layerId);
    Optional<Node> findByLayerIdAndEditorId(Long layerId, UUID editorId);
    Optional<Node> findFirstByNodeTypeAndNameIgnoreCase(NodeType nodeType, String name);
    @Query(value = """
            select distinct n.* from node n left join node_alias a on a.node_id=n.id
             where n.node_type='SYMBOLIC' and (
               lower(n.name)=lower(:key) or lower(coalesce(a.alias,''))=lower(:key)
               or lower(coalesce(n.properties->>'buildingCode',''))=lower(:key))
             limit 1
            """, nativeQuery = true)
    Optional<Node> findSymbolicBuilding(String key);
    List<Node> findAllByParentNodeIdAndFloor(Long parentNodeId, String floor);

    /** 그래프 적재용 — SYMBOLIC은 제외한다(ROUTING.md §3의 0비용 관통 방지). */
    @Query("select n from Node n where n.nodeType <> com.honggwart.map.domain.node.domain.NodeType.SYMBOLIC")
    List<Node> findAllTraversable();

    /**
     * 자손 중 ENTRANCE 노드 전체 (ROUTING.md §4).
     *
     * <p>{@code parent_node_id}를 재귀로 따라간다. 직계 자식만 보면 건물 → 층 → 출입구처럼
     * 중간 계층이 낀 경우를 놓치므로 {@code WITH RECURSIVE}로 자손 전체를 훑는다.
     */
    @Query(value = """
            WITH RECURSIVE descendants AS (
                SELECT id, parent_node_id, node_type FROM node WHERE parent_node_id = :rootId
                UNION ALL
                SELECT n.id, n.parent_node_id, n.node_type
                  FROM node n JOIN descendants d ON n.parent_node_id = d.id
            )
            SELECT * FROM node WHERE id IN (SELECT id FROM descendants WHERE node_type = 'ENTRANCE')
            """, nativeQuery = true)
    List<Node> findEntranceDescendants(Long rootId);

    /**
     * 자손 중 SYMBOLIC이 아닌 노드 전체 — ENTRANCE 자손이 하나도 없을 때의 폴백(ROUTING.md §4).
     */
    @Query(value = """
            WITH RECURSIVE descendants AS (
                SELECT id, parent_node_id, node_type FROM node WHERE parent_node_id = :rootId
                UNION ALL
                SELECT n.id, n.parent_node_id, n.node_type
                  FROM node n JOIN descendants d ON n.parent_node_id = d.id
            )
            SELECT * FROM node WHERE id IN (SELECT id FROM descendants WHERE node_type <> 'SYMBOLIC')
            """, nativeQuery = true)
    List<Node> findNonSymbolicDescendants(Long rootId);
}
