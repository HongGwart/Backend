package com.honggwart.map.domain.photo.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

public final class PlacePhotoDtos {
    private PlacePhotoDtos() {}

    @Schema(description = "추가 헤더 없이 GET으로 읽을 수 있는 사진 URL. 파일 존재 여부는 URL 발급 시 확인하지 않습니다.",
            requiredProperties = {"url", "expiresAt"})
    public record PhotoResponse(
            @Schema(format = "uri") String url,
            @Schema(type = "string", format = "date-time", description = "서명 URL 만료 시각(UTC, ISO 8601)")
            Instant expiresAt) {}

    @Schema(description = "등록 순서의 사진 목록. 첫 사진이 대표 사진이며 미등록은 빈 배열입니다.",
            requiredProperties = {"placeId", "photos"})
    public record PlacePhotosResponse(UUID placeId, List<PhotoResponse> photos) {
        public PlacePhotosResponse { photos = List.copyOf(photos); }
    }

    @Schema(description = "중복 ID는 최초 순서로 한 번만 처리합니다. 사진 미등록 장소는 items, 없는 장소는 missingPlaceIds에 반환합니다.",
            requiredProperties = {"items", "missingPlaceIds"})
    public record PlacePhotoBatchResponse(List<PlacePhotosResponse> items, List<UUID> missingPlaceIds) {
        public PlacePhotoBatchResponse {
            items = List.copyOf(items);
            missingPlaceIds = List.copyOf(missingPlaceIds);
        }
    }
}
