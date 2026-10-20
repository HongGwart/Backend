package com.honggwart.map.domain.placeinfo.importer;

import java.util.List;

/** Reviewed source text only: this format cannot create or move graph nodes. */
public record PlaceContentDocument(
        String sourceUrl,
        String sourceVersion,
        List<BuildingContent> buildings,
        List<FacilityContent> facilities) {

    public record BuildingContent(
            String sourceRecordKey,
            String buildingCode,
            String buildingName,
            String introduction,
            Boolean clearIntroduction,
            String mainEntranceText,
            String operatingHoursText,
            Boolean facilityInventoryComplete) {}

    public record FacilityContent(
            String sourceRecordKey,
            String buildingCode,
            String floor,
            List<Long> targetNodeIds,
            String category,
            String introduction,
            Boolean clearIntroduction,
            String operatingHoursText) {}
}
