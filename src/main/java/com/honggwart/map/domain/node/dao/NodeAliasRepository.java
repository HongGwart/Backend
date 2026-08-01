package com.honggwart.map.domain.node.dao;

import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;

import com.honggwart.map.domain.node.domain.NodeAlias;

public interface NodeAliasRepository extends JpaRepository<NodeAlias, Long> {

    List<NodeAlias> findAllByNodeId(Long nodeId);

    /** 토큰 펼침이 노드+부모의 별칭을 한 번에 읽도록 (SEARCH.md §3). */
    List<NodeAlias> findAllByNodeIdIn(List<Long> nodeIds);
}
