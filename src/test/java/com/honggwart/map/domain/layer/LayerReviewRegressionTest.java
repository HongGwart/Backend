package com.honggwart.map.domain.layer;

import static com.honggwart.map.domain.layer.dto.LayerDtos.*;
import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.honggwart.map.domain.graph.dao.EdgeRepository;
import com.honggwart.map.domain.graph.domain.WeightMode;
import com.honggwart.map.domain.layer.application.LayerWorkspaceService;
import com.honggwart.map.domain.layer.domain.LayerKind;
import com.honggwart.map.helper.IntegrationTest;

class LayerReviewRegressionTest extends IntegrationTest {
    @Autowired LayerWorkspaceService service;
    @Autowired EdgeRepository edges;
    @Autowired PlatformTransactionManager transactions;

    @Test
    void alternateDefaultLocationStillRequiresV2WhenNoNodesRemainAndPrimaryLocationIsRemoved() {
        String key = UUID.randomUUID().toString();
        LocationInput alternate = new LocationInput("H-" + key, "H " + key, "1", 1);
        Summary floor = service.create(new CreateRequest("review-mixed-" + key, "G-" + key,
                "G " + key, "4", 4, LayerKind.FLOOR_PLAN, List.of(alternate)));
        try {
            Location h = floor.locations().stream().filter(location -> location.floor().equals("1"))
                    .findFirst().orElseThrow();
            NodeLocation h1 = new NodeLocation(h.buildingNodeId(), h.floor(), h.floorOrder());
            Snapshot empty = service.saveSnapshot(floor.id(), request(floor.revision(), collection(), h1, Map.of()));
            Summary changed = service.updateLocations(floor.id(), new LocationsRequest(empty.revision(), List.of(alternate)));

            assertThat(changed.locations()).hasSize(1);
            assertThat(changed.defaultLocation()).isEqualTo(h1);
            assertThat(changed.requiresProtocolV2()).isTrue();
            assertThat(service.list(null)).noneMatch(layer -> layer.id() == floor.id());
        } finally {
            delete(floor.id());
        }
    }

    @Test
    void endpointMoveDoesNotOverwriteManualCostCommittedAfterIncidentEdgeWasCached() {
        String key = UUID.randomUUID().toString();
        Summary floor = service.create(new CreateRequest("review-floor-" + key, "R-" + key,
                "Review " + key, "1", 1));
        Summary shared = service.create(new CreateRequest("review-shared-" + key,
                null, null, null, null, LayerKind.SHARED_PATHS, null));
        try {
            UUID entranceId = UUID.randomUUID();
            Snapshot floorSnapshot = service.saveSnapshot(floor.id(), request(floor.revision(),
                    collection(point(entranceId, 126.92, 37.55)), floor.defaultLocation(), Map.of()));
            long entranceNodeId = ((Number) metadata(features(floorSnapshot).getFirst()).get("nodeId")).longValue();
            UUID localId = UUID.randomUUID();
            Map<String, Object> lineMetadata = new LinkedHashMap<>();
            lineMetadata.put("featureId", UUID.randomUUID().toString());
            lineMetadata.put("vertexRefs", List.of(
                    Map.of("nodeId", entranceNodeId, "ownerLayerId", floor.id()),
                    Map.of("editorId", localId.toString())));
            Map<String, Object> lineProperties = new LinkedHashMap<>();
            lineProperties.put("overlayable", lineMetadata);
            lineProperties.put("weightMode", "AUTO");
            lineProperties.put("indoor", false);
            lineProperties.put("edgeType", "OUTDOOR_PATH");
            Map<String, Object> line = feature(UUID.randomUUID(), "LineString",
                    List.of(List.of(126.92, 37.55), List.of(126.921, 37.551)), lineProperties);
            Snapshot sharedSnapshot = service.saveSnapshot(shared.id(), request(shared.revision(),
                    collection(point(localId, 126.921, 37.551), line), shared.defaultLocation(),
                    Map.of(floor.id(), floorSnapshot.revision())));
            assertThat(service.revision(shared.id(), 2).referenceRevisions())
                    .isEqualTo(sharedSnapshot.referenceRevisions());
            assertThat(service.revision(floor.id(), 2).referenceRevisions())
                    .isEqualTo(service.snapshot(floor.id(), 2).referenceRevisions())
                    .containsEntry(shared.id(), sharedSnapshot.revision());
            Map<String, Object> savedLine = features(sharedSnapshot).stream()
                    .filter(f -> "LineString".equals(map(f.get("geometry")).get("type"))).findFirst().orElseThrow();
            long edgeId = ((Number) ((List<?>) metadata(savedLine).get("segmentEdgeIds")).getFirst()).longValue();

            new TransactionTemplate(transactions).executeWithoutResult(status -> {
                // T1's first-level cache still contains AUTO, even after T2 commits MANUAL.
                var cached = edges.findById(edgeId).orElseThrow();
                assertThat(cached.getWeightMode()).isEqualTo(WeightMode.AUTO);
                CompletableFuture<Void> writer = CompletableFuture.runAsync(() -> {
                    Map<String, Object> properties = map(savedLine.get("properties"));
                    properties.put("weightMode", "MANUAL");
                    properties.put("weights", List.of(777.0));
                    service.saveSnapshot(shared.id(), request(sharedSnapshot.revision(), sharedSnapshot.geojson(),
                            shared.defaultLocation(), sharedSnapshot.referenceRevisions()));
                });
                try {
                    writer.get(30, TimeUnit.SECONDS);
                } catch (Exception exception) {
                    throw new AssertionError("The independent shared-path writer must commit before the endpoint move", exception);
                }
                assertThat(cached.getWeightMode()).isEqualTo(WeightMode.AUTO);
                map(features(floorSnapshot).getFirst().get("geometry"))
                        .put("coordinates", List.of(126.925, 37.555));
                service.saveSnapshot(floor.id(), request(floorSnapshot.revision(), floorSnapshot.geojson(),
                        floor.defaultLocation(), Map.of(shared.id(), sharedSnapshot.revision() + 1)));
            });

            var persisted = edges.findById(edgeId).orElseThrow();
            assertThat(persisted.getWeightMode()).isEqualTo(WeightMode.MANUAL);
            assertThat(persisted.getWeight()).isEqualTo(777.0);
            assertThat(service.snapshot(shared.id()).revision()).isEqualTo(sharedSnapshot.revision() + 2);
        } finally {
            delete(shared.id());
            delete(floor.id());
        }
    }

    private void delete(long id) {
        Summary layer = service.list().stream().filter(item -> item.id() == id).findFirst().orElseThrow();
        service.delete(id, new DeleteRequest(layer.name(), layer.revision(), 2));
    }

    private static SnapshotRequest request(long revision, Map<String, Object> geojson,
                                            NodeLocation location, Map<Long, Long> references) {
        return new SnapshotRequest(revision, geojson, List.of(), 2, location, references);
    }

    private static Map<String, Object> point(UUID id, double lng, double lat) {
        Map<String, Object> props = new LinkedHashMap<>();
        props.put("overlayable", Map.of("kind", "node", "editorId", id.toString()));
        props.put("nodeType", "WAYPOINT");
        return feature(id, "Point", List.of(lng, lat), props);
    }

    private static Map<String, Object> feature(UUID id, String type, Object coordinates, Map<String, Object> properties) {
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("type", "Feature"); result.put("id", id.toString()); result.put("properties", properties);
        result.put("geometry", new LinkedHashMap<>(Map.of("type", type, "coordinates", coordinates)));
        return result;
    }

    @SafeVarargs
    private static Map<String, Object> collection(Map<String, Object>... features) {
        return new LinkedHashMap<>(Map.of("type", "FeatureCollection", "features", new ArrayList<>(List.of(features))));
    }

    private static Map<String, Object> metadata(Map<String, Object> feature) {
        return map(map(feature.get("properties")).get("overlayable"));
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> map(Object raw) { return (Map<String, Object>) raw; }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> features(Snapshot snapshot) {
        return (List<Map<String, Object>>) snapshot.geojson().get("features");
    }
}
