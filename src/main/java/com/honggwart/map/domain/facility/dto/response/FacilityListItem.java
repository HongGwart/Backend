package com.honggwart.map.domain.facility.dto.response;

import io.swagger.v3.oas.annotations.media.Schema;
import java.util.UUID;

/** One canonical facility, regardless of its number of physical access points. */
@Schema(requiredProperties = {
        "placeId", "legacyNodeId", "displayName", "category", "onCampus",
        "buildingPlaceId", "buildingCode", "buildingName", "floor", "floorOrder", "roomNumber",
        "lat", "lng", "entranceCount", "introduction", "operatingHoursText"
})
public record FacilityListItem(
        @Schema(description = "장소 상세 조회 및 길찾기에 사용할 장소 UUID") UUID placeId,
        @Schema(description = "기존 노드 API용 대표 노드 ID") long legacyNodeId,
        String displayName,
        @Schema(description = "저장된 카테고리 코드", example = "CAFE") String category,
        boolean onCampus,
        @Schema(types = {"string", "null"}, format = "uuid") UUID buildingPlaceId,
        @Schema(description = "등록된 건물 코드. 건물 프로필이 없으면 null", types = {"string", "null"}) String buildingCode,
        @Schema(description = "건물 프로필 명칭, 없으면 건물 장소 표시명. 소속 건물이 없으면 null",
                types = {"string", "null"}) String buildingName,
        @Schema(types = {"string", "null"}) String floor,
        @Schema(types = {"integer", "null"}, format = "int32") Integer floorOrder,
        @Schema(types = {"string", "null"}) String roomNumber,
        @Schema(description = "대표 접근점의 위도. 실제 길찾기 출입구는 경로 API가 선택한다") double lat,
        @Schema(description = "대표 접근점의 경도") double lng,
        @Schema(description = "해당 시설의 접근점 수") long entranceCount,
        @Schema(description = "시설 자체 소개. 미등록이면 null이며 건물 소개로 대체하지 않는다",
                types = {"string", "null"}) String introduction,
        @Schema(description = "운영시간 원문. 미등록이면 null이며 실시간 영업 여부가 아니다",
                types = {"string", "null"}) String operatingHoursText
) {}
