package com.honggwart.map.domain.routing.domain.graph;

import java.util.List;
import java.util.UUID;

/** Immutable routing projection, captured together with the physical graph. */
public record GraphPlace(UUID id, String kind, String displayName, String status,
                         UUID buildingPlaceId, Long legacyNodeId,
                         List<Long> accessNodeIds, Long displayNodeId) {
    public GraphPlace {
        accessNodeIds = List.copyOf(accessNodeIds);
    }
}
