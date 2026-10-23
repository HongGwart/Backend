package com.honggwart.map.domain.placeinfo.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;
import java.util.UUID;

/** Public display content. Graph identity remains nodeId; photographs are out of scope. */
public final class PlaceInfoDtos {
    private PlaceInfoDtos() {}

    public enum PlaceKind { BUILDING, ROOM, FACILITY, UNKNOWN }
    public enum IntroductionSource { BUILDING, FACILITY }
    public enum IntroductionStatus { AVAILABLE, MISSING, UNRESOLVED }

    @Schema(requiredProperties = {"nodeId", "code", "name"})
    public record BuildingSummary(long nodeId, String code, String name) {}
    @Schema(requiredProperties = {"category", "count"})
    public record FacilityCount(String category, long count) {}
    @Schema(requiredProperties = {"facilityId", "category", "onCampus", "operatingHoursText"})
    public record FacilitySummary(@Schema(types={"integer","null"},format="int64") Long facilityId, String category, boolean onCampus,
            @Schema(types = {"string", "null"}, description = "시설 자체 운영시간 원문. 건물 시간을 상속하지 않습니다.")
            String operatingHoursText) {}

    @Schema(description = "건물 콘텐츠. 원문 공란은 null이며 영업 여부를 추정하지 않습니다.",
            requiredProperties = {"nodeId", "code", "name", "introduction", "introductionStatus", "mainEntranceText", "operatingHoursText", "facilityCounts", "placeId"})
    public record BuildingInfoResponse(
            long nodeId, String code, String name,
            @Schema(types = {"string", "null"}) String introduction,
            IntroductionStatus introductionStatus,
            @Schema(types = {"string", "null"}) String mainEntranceText,
            @Schema(types = {"string", "null"}) String operatingHoursText,
            @Schema(types = {"array", "null"}, description = "목록 완전성이 검증된 경우만 집계. 미확인은 null, 확인된 0개는 [].")
            List<FacilityCount> facilityCounts, UUID placeId) {
        public BuildingInfoResponse(long nodeId,String code,String name,String introduction,IntroductionStatus introductionStatus,
                String mainEntranceText,String operatingHoursText,List<FacilityCount> facilityCounts) {
            this(nodeId,code,name,introduction,introductionStatus,mainEntranceText,operatingHoursText,facilityCounts,null);
        }
    }

    @Schema(description = "건물은 자체 소개, 일반 호실은 건물 소개, 시설은 자체 소개를 반환합니다. 시설 소개 공란은 건물 소개로 대체하지 않습니다.",
            requiredProperties = {"nodeId", "kind", "displayName", "building", "floor", "floorOrder", "roomNumber", "introduction", "introductionSource", "introductionSourceNodeId", "introductionStatus", "facility", "placeId"})
    public record PlaceInfoResponse(
            long nodeId, PlaceKind kind,
            @Schema(types = {"string", "null"}) String displayName,
            @Schema(nullable = true) BuildingSummary building,
            @Schema(types = {"string", "null"}, description = "B1, L 등 원래 층 코드. 건물은 null.") String floor,
            @Schema(types = {"integer", "null"}) Integer floorOrder,
            @Schema(types = {"string", "null"}) String roomNumber,
            @Schema(types = {"string", "null"}) String introduction,
            @Schema(nullable = true) IntroductionSource introductionSource,
            @Schema(types = {"integer", "null"}, format = "int64") Long introductionSourceNodeId,
            IntroductionStatus introductionStatus,
            @Schema(nullable = true) FacilitySummary facility, UUID placeId) {
        public PlaceInfoResponse(long nodeId,PlaceKind kind,String displayName,BuildingSummary building,String floor,Integer floorOrder,
                String roomNumber,String introduction,IntroductionSource introductionSource,Long introductionSourceNodeId,
                IntroductionStatus introductionStatus,FacilitySummary facility) {
            this(nodeId,kind,displayName,building,floor,floorOrder,roomNumber,introduction,introductionSource,
                introductionSourceNodeId,introductionStatus,facility,null);
        }
    }

    @Schema(description = "중복 ID는 최초 입력 순서로 한 번만 반환합니다. 없는 ID도 최초 입력 순서로 missingNodeIds에 반환합니다.",
            requiredProperties = {"items", "missingNodeIds"})
    public record PlaceInfoBatchResponse(List<PlaceInfoResponse> items, List<Long> missingNodeIds) {}
}
