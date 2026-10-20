package com.honggwart.map.domain.place.domain.event;
import java.util.Set;
import java.util.UUID;
public record PlaceChangedEvent(Set<UUID> placeIds) {
    public PlaceChangedEvent { placeIds = Set.copyOf(placeIds); }
}
