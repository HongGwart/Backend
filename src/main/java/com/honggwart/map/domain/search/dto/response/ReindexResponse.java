package com.honggwart.map.domain.search.dto.response;

/**
 * 해당 API가 대상으로 하는 문서 수. /places/reindex는 장소 수이고,
 * /reindex는 장소 모드에서 장소 수, 기존 모드에서 노드 수다.
 * 장소 모드의 /reindex는 미매핑 검색용 노드 인덱스도 동기화하지만 합산하지 않는다.
 */
public record ReindexResponse(int indexed) {
}
