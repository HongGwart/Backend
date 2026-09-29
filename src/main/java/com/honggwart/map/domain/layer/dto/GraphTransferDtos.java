package com.honggwart.map.domain.layer.dto;

import java.util.List;
import java.util.Map;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;

/** Explicit graph adoption/transfer. A preview never changes the graph. */
public final class GraphTransferDtos {
    private GraphTransferDtos() {}

    public record Location(Long buildingNodeId, String floor, int floorOrder) {}
    public record NodeCandidate(long nodeId, Long ownerLayerId, String name, String nodeType,
                                double lng, double lat, Location location) {}
    public record EdgeCandidate(long edgeId, Long ownerLayerId, long fromNodeId, long toNodeId,
                                String edgeType, boolean indoor, double weight) {}
    public record Candidates(List<NodeCandidate> nodes, List<EdgeCandidate> edges) {}
    public record Request(@Positive long targetLayerId, @NotNull List<Long> nodeIds,
                          @NotNull List<Long> edgeIds, Map<Long,Long> expectedRevisions,
                          String previewToken) {}
    public record LocationChange(long nodeId, Location from, Location to) {}
    public record Preview(long targetLayerId, List<Long> nodeIds, List<Long> edgeIds,
                          List<Long> retainedNodeIds, List<Long> affectedLayerIds,
                          Map<Long,Long> expectedRevisions, String previewToken,
                          int nodeCount, int edgeCount, List<LocationChange> locationsChanged,
                          Map<Long,Long> updatedRevisions) {}
}
