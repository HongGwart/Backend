package com.honggwart.map.domain.place.domain;
import java.util.UUID;
public record FacilityContent(UUID placeId, String category, boolean onCampus, String introduction,
                              String operatingHoursText, Long legacyFacilityId) {}
