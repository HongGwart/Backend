package com.honggwart.map.domain.graph.dao;

import java.util.List;
import java.util.Optional;
import java.util.Collection;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.Lock;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import com.honggwart.map.domain.graph.domain.Edge;

public interface EdgeRepository extends JpaRepository<Edge, Long> {
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select e from Edge e where e.id = :id")
    Optional<Edge> findLockedById(Long id);

    /** Read dependency identities without caching mutable edge state before owner locks. */
    @Query("select e.id, owner.id, e.fromNode.id, e.toNode.id from Edge e left join e.layer owner "
            + "where e.fromNode.id in :nodeIds or e.toNode.id in :nodeIds")
    List<Object[]> findIncidentOwnership(Collection<Long> nodeIds);

    @Query("select fromOwner.id, toOwner.id from Edge e "
            + "left join e.fromNode.layer fromOwner left join e.toNode.layer toOwner where e.layer.id = :layerId")
    List<Object[]> findEndpointOwnersByLayerId(Long layerId);

    @Query("select e from Edge e join fetch e.fromNode f join fetch e.toNode t "
            + "left join e.layer owner where (f.id in :nodeIds or t.id in :nodeIds) "
            + "and (owner.id is null or owner.id <> :layerId)")
    List<Edge> findForeignIncidentWithNodes(Long layerId, Collection<Long> nodeIds);

    List<Edge> findAllByFromNodeId(Long fromNodeId);

    List<Edge> findAllByToNodeId(Long toNodeId);
    List<Edge> findAllByLayerIdOrderByEditorFeatureIdAscEditorSegmentIndexAsc(Long layerId);
    void deleteAllByLayerId(Long layerId);
    boolean existsByFromNodeIdOrToNodeId(Long fromNodeId, Long toNodeId);

    /**
     * 그래프 적재용 일괄 조회.
     *
     * <p>{@code fromNode}/{@code toNode}를 함께 가져온다. 지연 로딩에 맡기면 간선 수만큼
     * 추가 쿼리가 나가 기동 시 N+1이 된다(간선 수천 개면 그대로 수천 쿼리).
     */
    @Query("select e from Edge e join fetch e.fromNode join fetch e.toNode")
    List<Edge> findAllWithNodes();
}
