package com.honggwart.map.domain.node.dto.request;

import jakarta.validation.constraints.NotBlank;

/** 노드 별칭 추가 요청 (API.md §3). */
public record AliasCreateRequest(
        @NotBlank(message = "alias는 비어 있을 수 없습니다") String alias
) {
}
