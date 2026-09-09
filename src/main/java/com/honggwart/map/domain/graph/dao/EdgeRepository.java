package com.honggwart.map.domain.graph.dao;

import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import com.honggwart.map.domain.graph.domain.Edge;

public interface EdgeRepository extends JpaRepository<Edge, Long> {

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
