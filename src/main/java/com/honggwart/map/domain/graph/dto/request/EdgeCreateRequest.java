package com.honggwart.map.domain.graph.dto.request;

import java.util.Map;

import com.honggwart.map.domain.graph.domain.EdgeType;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;

/**
 * 간선 생성·수정 요청 (API.md §3·§4).
 *
 * <p>POST와 PUT이 같은 본문을 쓴다 — 수정은 전체 교체(PUT 의미)다.
 */
public record EdgeCreateRequest(
        @NotNull(message = "fromNodeId는 필수입니다") Long fromNodeId,
        @NotNull(message = "toNodeId는 필수입니다") Long toNodeId,
        @NotNull(message = "weight는 필수입니다")
        @Positive(message = "weight는 0보다 커야 합니다") Double weight,
        @NotNull(message = "edgeType은 필수입니다") EdgeType edgeType,
        @NotNull(message = "isIndoor는 필수입니다") Boolean isIndoor,
        Boolean bidirectional,
        Map<String, Object> properties
) {
    public boolean bidirectionalOrDefault() {
        return bidirectional == null || bidirectional;
    }
}
