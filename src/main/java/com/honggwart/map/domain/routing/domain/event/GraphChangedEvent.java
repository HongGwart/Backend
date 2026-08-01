package com.honggwart.map.domain.routing.domain.event;

/**
 * 그래프 구조(노드·간선)가 바뀌었음을 알린다 (API.md §3 동기화 트리거).
 *
 * <p>커밋 후 {@link GraphRegistry#reload()}를 부른다. 인메모리 그래프는 트랜잭션을 따라
 * 갱신되지 않으므로, 이 이벤트가 없으면 DB와 그래프가 조용히 어긋난다.
 */
public record GraphChangedEvent() {
}
