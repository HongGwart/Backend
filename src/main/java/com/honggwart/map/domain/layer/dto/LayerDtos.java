package com.honggwart.map.domain.layer.dto;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import jakarta.validation.constraints.*;

public final class LayerDtos {
    private LayerDtos() {}

    public record CreateRequest(
            @NotBlank @Size(max=120) String name,
            @NotBlank @Size(max=40) String buildingCode,
            @NotBlank @Size(max=200) String buildingName,
            @NotBlank @Size(max=20) String floor,
            @NotNull Integer floorOrder) {}

    public record RenameRequest(@NotBlank @Size(max=120) String name, long expectedRevision) {}
    public record CopyRequest(@NotBlank @Size(max=120) String name,
                              @NotBlank @Size(max=40) String buildingCode,
                              @NotBlank @Size(max=200) String buildingName,
                              @NotBlank @Size(max=20) String floor,
                              @NotNull Integer floorOrder,
                              long expectedRevision) {}
    public record DeleteRequest(@NotBlank String confirmationName, long expectedRevision) {}

    public record Summary(long id, String name, long buildingNodeId, String buildingCode,
                          String buildingName, String floor, int floorOrder, long revision,
                          LocalDateTime updatedAt) {}

    public record SnapshotRequest(long expectedRevision, Map<String,Object> geojson,
                                  List<ImageTransform> images) {}
    public record Snapshot(long layerId, long revision, Map<String,Object> geojson,
                           List<ImageMeta> images) {}

    public record ImageTransform(UUID id, double opacity, double scale, double rotation,
                                 double x, double y, int naturalWidth, int naturalHeight,
                                 Map<String,Object> geo) {}
    public record ImageMeta(UUID id, String name, String contentType, long sizeBytes,
                            String contentHash, String contentUrl, double opacity,
                            double scale, double rotation, double x, double y,
                            int naturalWidth, int naturalHeight, Map<String,Object> geo) {}

    public record VerticalConnectionRequest(long sourceNodeId, long targetNodeId,
                                            @NotBlank String transport,
                                            @Positive double weight,
                                            boolean bidirectional,
                                            long sourceExpectedRevision,
                                            long targetExpectedRevision) {}
}
