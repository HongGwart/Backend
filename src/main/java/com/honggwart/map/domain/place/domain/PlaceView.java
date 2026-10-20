package com.honggwart.map.domain.place.domain;

import java.util.List;
import java.util.UUID;

public record PlaceView(UUID id, String kind, String displayName, UUID buildingPlaceId,
                        String floor, Integer floorOrder, String roomNumber, boolean searchable,
                        String status, Long legacyNodeId, long version,
                        List<PlaceMember> members, List<String> aliases) {
    public PlaceView { members = List.copyOf(members); aliases = List.copyOf(aliases); }
    public boolean active() { return "ACTIVE".equals(status); }
}
