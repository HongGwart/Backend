package com.honggwart.map.domain.facility.dto.request;

import java.util.Map;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;

/**
 * 시설 생성·수정 요청 (API.md §3·§4).
 *
 * <p>{@code nodeId}는 필수다. 이름·좌표·검색 가능 여부는 노드 쪽에서 설정한다(DATA_MODEL.md §2).
 */
public record FacilityCreateRequest(
        @NotNull(message = "nodeId는 필수입니다") Long nodeId,
        @NotBlank(message = "category는 비어 있을 수 없습니다") String category,
        Boolean onCampus,
        Map<String, Object> properties
) {
    public boolean onCampusOrDefault() {
        return onCampus == null || onCampus;
    }
}
