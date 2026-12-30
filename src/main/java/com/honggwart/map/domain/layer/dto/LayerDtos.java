package com.honggwart.map.domain.layer.dto;

import com.honggwart.map.domain.layer.domain.LayerKind;
import com.honggwart.map.domain.place.application.PlaceCommands.ChangeSet;
import com.honggwart.map.domain.place.domain.PlaceView;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;

public final class LayerDtos {
    private LayerDtos() {}

    public record LocationInput(@NotBlank @Size(max=40) String buildingCode,
                                @NotBlank @Size(max=200) String buildingName,
                                @NotBlank @Size(max=20) String floor, @NotNull Integer floorOrder) {}
    public record Location(long buildingNodeId, String buildingCode, String buildingName,
                           String floor, int floorOrder) {}
    public record NodeLocation(Long buildingNodeId, String floor, Integer floorOrder) {}
    public record LocationsRequest(long expectedRevision, @NotNull List<@Valid LocationInput> locations) {}
    public record CreateRequest(@NotBlank @Size(max=120) String name,
                                @Size(max=40) String buildingCode, @Size(max=200) String buildingName,
                                @Size(max=20) String floor, Integer floorOrder,
                                LayerKind kind, List<@Valid LocationInput> locations) {
        public CreateRequest(String name, String buildingCode, String buildingName, String floor, Integer floorOrder) {
            this(name, buildingCode, buildingName, floor, floorOrder, LayerKind.FLOOR_PLAN, null);
        }
    }
    public record RenameRequest(@NotBlank @Size(max=120) String name, long expectedRevision, Integer protocolVersion) {
        public RenameRequest(String name, long expectedRevision) { this(name, expectedRevision, null); }
    }
    public record CopyRequest(@NotBlank @Size(max=120) String name,
                              @NotBlank @Size(max=40) String buildingCode,
                              @NotBlank @Size(max=200) String buildingName,
                              @NotBlank @Size(max=20) String floor, @NotNull Integer floorOrder,
                              long expectedRevision, Integer protocolVersion) {
        public CopyRequest(String name, String buildingCode, String buildingName, String floor, Integer floorOrder, long expectedRevision) {
            this(name, buildingCode, buildingName, floor, floorOrder, expectedRevision, null);
        }
    }
    public record DeleteRequest(@NotBlank String confirmationName, long expectedRevision, Integer protocolVersion,
                                ChangeSet placeChanges, Map<Long,Long> referenceRevisions) {
        public DeleteRequest(String name, long revision) { this(name, revision, null, null, null); }
        public DeleteRequest(String name, long revision, Integer version) { this(name, revision, version, null, null); }
    }
    public record Summary(long id, String name, Long buildingNodeId, String buildingCode,
                          String buildingName, String floor, int floorOrder, long revision,
                          LocalDateTime updatedAt, LayerKind kind, List<Location> locations,
                          NodeLocation defaultLocation, boolean requiresProtocolV2) {}
    public record SnapshotRequest(long expectedRevision,
                                  @Schema(description = "Owned GeoJSON FeatureCollection; references are separate") Map<String,Object> geojson,
                                  List<ImageTransform> images, Integer protocolVersion,
                                  NodeLocation defaultLocation, Map<Long,Long> referenceRevisions,
                                  ChangeSet placeChanges) {
        public SnapshotRequest(long revision, Map<String,Object> geojson, List<ImageTransform> images) {
            this(revision, geojson, images, null, null, null, null);
        }
        public SnapshotRequest(long revision, Map<String,Object> geojson, List<ImageTransform> images,
                               Integer version, NodeLocation location, Map<Long,Long> references) {
            this(revision, geojson, images, version, location, references, null);
        }
    }
    public record Snapshot(long layerId, long revision, Map<String,Object> geojson,
                           List<ImageMeta> images, int protocolVersion, NodeLocation defaultLocation,
                           Map<Long,Long> referenceRevisions, List<Map<String,Object>> references,
                           List<Location> locations, List<PlaceView> places) {
        public Snapshot(long layerId, long revision, Map<String,Object> geojson, List<ImageMeta> images,
                        int protocolVersion, NodeLocation defaultLocation, Map<Long,Long> referenceRevisions,
                        List<Map<String,Object>> references) {
            this(layerId,revision,geojson,images,protocolVersion,defaultLocation,referenceRevisions,references,List.of(),List.of());
        }
        public Snapshot(long layerId, long revision, Map<String,Object> geojson, List<ImageMeta> images,
                        int protocolVersion, NodeLocation defaultLocation, Map<Long,Long> referenceRevisions,
                        List<Map<String,Object>> references, List<Location> locations) {
            this(layerId,revision,geojson,images,protocolVersion,defaultLocation,referenceRevisions,references,locations,List.of());
        }
    }
    public record ImageTransform(UUID id, double opacity, double scale, double rotation,
                                 double x, double y, int naturalWidth, int naturalHeight,
                                 Map<String,Object> geo) {}
    public record Revision(long layerId, long revision, Map<Long,Long> referenceRevisions, int protocolVersion) {}
    public record ImageMeta(UUID id, String name, String contentType, long sizeBytes,
                            String contentHash, String contentUrl, double opacity,
                            double scale, double rotation, double x, double y,
                            int naturalWidth, int naturalHeight, Map<String,Object> geo) {}
    public record VerticalConnectionRequest(long sourceNodeId, long targetNodeId,
                                            @NotBlank String transport, @Positive double weight,
                                            boolean bidirectional, long sourceExpectedRevision,
                                            long targetExpectedRevision, Integer protocolVersion) {
        public VerticalConnectionRequest(long sourceNodeId, long targetNodeId, String transport, double weight,
                                         boolean bidirectional, long sourceExpectedRevision, long targetExpectedRevision) {
            this(sourceNodeId, targetNodeId, transport, weight, bidirectional, sourceExpectedRevision, targetExpectedRevision, null);
        }
    }
}
