package com.honggwart.map.domain.node.domain.event;

/** 노드가 삭제됐음을 알린다 (SEARCH.md §4). 리스너가 색인에서 제거한다. */
public record NodeDeletedEvent(long nodeId) {
}
