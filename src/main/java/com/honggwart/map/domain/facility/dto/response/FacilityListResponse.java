package com.honggwart.map.domain.facility.dto.response;

import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;

@Schema(requiredProperties = {"items"})
public record FacilityListResponse(
        @Schema(description = "조건에 맞는 모든 공개 시설. 표시명, 장소 UUID 오름차순. 없으면 빈 배열")
        List<FacilityListItem> items
) {}
