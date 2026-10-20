package com.honggwart.map.domain.place.domain;

public record PlaceMember(long nodeId, String role, boolean primary, String name,
                          double lat, double lng, String floor, int floorOrder,
                          String nodeType, Long layerId) {
    public boolean access() { return !"BUILDING_ANCHOR".equals(role); }
}
