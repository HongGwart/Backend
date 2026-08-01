package com.honggwart.map.domain.node.domain.event;

/**
 * 노드 색인 갱신이 필요한 변경이 커밋됐음을 알린다 (SEARCH.md §4).
 *
 * <p>Node 자체뿐 아니라 <b>NodeAlias·Facility 변경도 이 이벤트를 발행한다</b> — 별칭이 바뀌면
 * 토큰이 달라지고, 시설이 바뀌면 도큐먼트의 {@code category}가 달라지기 때문이다.
 */
public record NodePersistedEvent(long nodeId) {
}
