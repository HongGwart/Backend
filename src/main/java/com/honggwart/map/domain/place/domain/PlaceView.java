package com.honggwart.map.domain.place.domain;

import java.util.Comparator;
import java.util.List;
import java.util.UUID;

public record PlaceView(UUID id, String kind, String displayName, UUID buildingPlaceId,
                        String floor, Integer floorOrder, String roomNumber, boolean searchable,
                        String status, Long legacyNodeId, long version,
                        List<PlaceMember> members, List<String> aliases) {
    public PlaceView { members = List.copyOf(members); aliases = List.copyOf(aliases); }
    public boolean active() { return "ACTIVE".equals(status); }

    /** The representative floor alone cannot describe a room spanning multiple floors. */
    public List<PlaceFloor> accessFloors() {
        return members.stream().filter(PlaceMember::access)
                .map(member -> new PlaceFloor(member.floor(), member.floorOrder()))
                .distinct()
                .sorted(Comparator.comparingInt(PlaceFloor::floorOrder).thenComparing(PlaceFloor::floor))
                .toList();
    }
}
