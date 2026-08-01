package com.honggwart.map.domain.search.dto.response;

/** 전체 재색인 결과. 색인된 도큐먼트 수를 돌려준다(SEARCH.md §6). */
public record ReindexResponse(int indexed) {
}
