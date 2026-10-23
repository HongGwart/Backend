package com.honggwart.map.domain.layer;

import static com.honggwart.map.domain.layer.dto.LayerDtos.*;
import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import com.honggwart.map.domain.graph.domain.EdgeType;
import com.honggwart.map.domain.layer.application.LayerWorkspaceService;
import com.honggwart.map.domain.layer.domain.LayerKind;
import com.honggwart.map.domain.routing.application.GraphRegistry;
import com.honggwart.map.domain.routing.application.RouteService;
import com.honggwart.map.domain.routing.domain.RouteResult;
import com.honggwart.map.domain.routing.domain.RoutingMode;
import com.honggwart.map.domain.routing.domain.algorithm.Dijkstra;
import com.honggwart.map.domain.routing.domain.instruction.StepType;
import com.honggwart.map.domain.search.application.SearchService;
import com.honggwart.map.domain.search.dto.response.NodeSuggestionResponse;
import com.honggwart.map.helper.IntegrationTest;

/** Service calls commit independently so the real indexing and graph event listeners run. */
class WorkspaceIntegrationRegressionTest extends IntegrationTest {
    @Autowired LayerWorkspaceService service;
    @Autowired SearchService search;
    @Autowired GraphRegistry graphs;
    @Autowired RouteService routes;

    @Test
    void changingRoomFromG4ToH1UpdatesSearchAndRoutingGraphAfterCommit() {
        String key = UUID.randomUUID().toString();
        String gName = "G동 " + key;
        String hName = "H동 " + key;
        String searchName = "소속검증" + key.substring(0, 8);
        Summary layer = service.create(new CreateRequest("integration-mixed-" + key,
                "G-" + key, gName, "4", 4, LayerKind.FLOOR_PLAN,
                List.of(new LocationInput("H-" + key, hName, "1", 1))));
        try {
            Location h = layer.locations().stream().filter(location -> location.floor().equals("1"))
                    .findFirst().orElseThrow();
            UUID editorId = UUID.randomUUID();
            Map<String, Object> room = point(editorId, List.of(126.92, 37.55), layer.defaultLocation());
            Map<String, Object> properties = map(room.get("properties"));
            properties.put("nodeType", "POI");
            properties.put("searchable", true);
            properties.put("name", searchName);
            properties.put("roomNumber", "101");

            Snapshot first = service.saveSnapshot(layer.id(), request(layer.revision(),
                    collection(room), layer.defaultLocation(), Map.of()));
            long roomId = nodeId(pointWithId(first, editorId));
            assertSearchDisplayName(searchName, roomId, gName + " 101호");
            assertThat(graphs.snapshot().node(roomId).floor()).isEqualTo("4");
            assertThat(graphs.snapshot().symbolicAncestor(roomId).id()).isEqualTo(layer.buildingNodeId());

            map(pointWithId(first, editorId).get("properties")).put("location",
                    location(new NodeLocation(h.buildingNodeId(), "1", 1)));
            Snapshot moved = service.saveSnapshot(layer.id(), request(first.revision(),
                    first.geojson(), layer.defaultLocation(), first.referenceRevisions()));

            assertThat(nodeId(pointWithId(moved, editorId))).isEqualTo(roomId);
            assertSearchDisplayName(searchName, roomId, hName + " 101호");
            assertThat(graphs.snapshot().node(roomId).floor()).isEqualTo("1");
            assertThat(graphs.snapshot().node(roomId).floorOrder()).isEqualTo(1);
            assertThat(graphs.snapshot().symbolicAncestor(roomId).id()).isEqualTo(h.buildingNodeId());
        } finally {
            delete(layer.id());
        }
    }

    @Test
    void overlappingSharedLayersConnectOnlyThroughExplicitStairAndGiveNeutralDirections() {
        Summary lower = shared("lower");
        Summary upper = shared("upper");
        try {
            UUID lowerA = UUID.randomUUID(), lowerB = UUID.randomUUID();
            UUID upperA = UUID.randomUUID(), upperB = UUID.randomUUID();
            List<Double> a = List.of(126.92, 37.55), b = List.of(126.921, 37.551);
            Snapshot lowerSaved = saveSharedPair(lower, lowerA, lowerB, a, b);
            Snapshot upperSaved = saveSharedPair(upper, upperA, upperB, a, b);
            long lowerAId = nodeId(pointWithId(lowerSaved, lowerA));
            long lowerBId = nodeId(pointWithId(lowerSaved, lowerB));
            long upperAId = nodeId(pointWithId(upperSaved, upperA));
            long upperBId = nodeId(pointWithId(upperSaved, upperB));

            assertThat(List.of(lowerAId, lowerBId, upperAId, upperBId)).doesNotHaveDuplicates();
            assertThat(graphs.snapshot().node(lowerAId).lat()).isEqualTo(graphs.snapshot().node(upperAId).lat());
            assertThat(graphs.snapshot().node(lowerAId).lng()).isEqualTo(graphs.snapshot().node(upperAId).lng());
            assertThat(Dijkstra.search(graphs.snapshot(), List.of(lowerAId), List.of(lowerBId), RoutingMode.SHORTEST))
                    .isPresent();
            assertThat(Dijkstra.search(graphs.snapshot(), List.of(upperAId), List.of(upperBId), RoutingMode.SHORTEST))
                    .isPresent();
            assertThat(Dijkstra.search(graphs.snapshot(), List.of(lowerAId), List.of(upperAId), RoutingMode.SHORTEST))
                    .isEmpty();
            assertThat(routes.route(upperAId, lowerAId, Set.of(RoutingMode.SHORTEST))).isEmpty();

            UUID stairId = UUID.randomUUID();
            Map<String, Object> stair = line(stairId, List.of(b, b), List.of(
                    Map.of("editorId", lowerB.toString()),
                    Map.of("nodeId", upperBId, "ownerLayerId", upper.id())), "STAIR", "MANUAL", List.of(7.5));
            features(lowerSaved).add(stair);
            Snapshot connected = service.saveSnapshot(lower.id(), request(lowerSaved.revision(),
                    lowerSaved.geojson(), lower.defaultLocation(), Map.of(upper.id(), upperSaved.revision())));
            long stairEdgeId = segmentId(connected, stairId);

            var found = Dijkstra.search(graphs.snapshot(), List.of(lowerAId), List.of(upperAId), RoutingMode.SHORTEST)
                    .orElseThrow();
            assertThat(found.nodePath()).containsExactly(lowerAId, lowerBId, upperBId, upperAId);
            assertThat(found.edgePath()).contains(stairEdgeId);
            assertThat(graphs.snapshot().edge(stairEdgeId).weight()).isEqualTo(7.5);
            assertThat(graphs.snapshot().node(lowerBId).sharedLayerId()).isEqualTo(lower.id());
            assertThat(graphs.snapshot().node(upperBId).sharedLayerId()).isEqualTo(upper.id());
            assertNeutralStair(routes.route(lowerAId, upperAId, Set.of(RoutingMode.SHORTEST)).getFirst());
            assertNeutralStair(routes.route(upperAId, lowerAId, Set.of(RoutingMode.SHORTEST)).getFirst());
        } finally {
            // The referencing workspace must be removed before its referenced nodes.
            delete(lower.id());
            delete(upper.id());
        }
    }

    private void assertSearchDisplayName(String query, long nodeId, String expected) {
        assertThat(search.autocomplete(query, 50)).filteredOn(result -> result.nodeId() == nodeId)
                .extracting(NodeSuggestionResponse::displayName).containsExactly(expected);
    }

    private static void assertNeutralStair(RouteResult route) {
        assertThat(route.summary().features().stairs()).isEqualTo(1);
        assertThat(route.steps()).filteredOn(step -> step.type() == StepType.FLOOR_CHANGE)
                .singleElement().satisfies(step -> {
                    assertThat(step.instruction()).isEqualTo("계단을 이용하세요");
                    assertThat(step.meta().transport()).isEqualTo(EdgeType.STAIR);
                    assertThat(step.meta().fromFloor()).isNull();
                    assertThat(step.meta().toFloor()).isNull();
                    assertThat(step.meta().fromFloorOrder()).isZero();
                    assertThat(step.meta().toFloorOrder()).isZero();
                    assertThat(step.context().indoor()).isFalse();
                    assertThat(step.context().buildingNodeId()).isNull();
                    assertThat(step.context().floor()).isNull();
                });
        assertThat(route.polyline()).allSatisfy(point -> {
            assertThat(point.floor()).isNull();
            assertThat(point.floorOrder()).isZero();
        });
    }

    private Snapshot saveSharedPair(Summary layer, UUID aId, UUID bId, List<Double> a, List<Double> b) {
        return service.saveSnapshot(layer.id(), request(layer.revision(), collection(
                point(aId, a, layer.defaultLocation()), point(bId, b, layer.defaultLocation()),
                line(UUID.randomUUID(), List.of(a, b), List.of(Map.of("editorId", aId.toString()),
                        Map.of("editorId", bId.toString())), "OUTDOOR_PATH", "AUTO", null)),
                layer.defaultLocation(), Map.of()));
    }

    private Summary shared(String name) {
        return service.create(new CreateRequest("integration-" + name + "-" + UUID.randomUUID(),
                null, null, null, null, LayerKind.SHARED_PATHS, null));
    }

    private void delete(long id) {
        Summary layer = service.list().stream().filter(item -> item.id() == id).findFirst().orElseThrow();
        service.delete(id, new DeleteRequest(layer.name(), layer.revision(), 2));
    }

    private static SnapshotRequest request(long revision, Map<String, Object> geojson,
                                           NodeLocation location, Map<Long, Long> references) {
        return new SnapshotRequest(revision, geojson, List.of(), 2, location, references);
    }

    private static Map<String, Object> point(UUID id, List<Double> coordinates, NodeLocation location) {
        Map<String, Object> props = new LinkedHashMap<>();
        props.put("overlayable", Map.of("kind", "node", "editorId", id.toString()));
        props.put("nodeType", "WAYPOINT");
        props.put("searchable", false);
        props.put("location", location(location));
        return feature(id, "Point", coordinates, props);
    }

    private static Map<String, Object> location(NodeLocation location) {
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("buildingNodeId", location.buildingNodeId());
        result.put("floor", location.floor());
        result.put("floorOrder", location.floorOrder());
        return result;
    }

    private static Map<String, Object> line(UUID id, Object coordinates, List<Map<String, Object>> references,
                                            String type, String mode, List<Double> weights) {
        Map<String, Object> props = new LinkedHashMap<>();
        props.put("overlayable", Map.of("featureId", id.toString(), "vertexRefs", references));
        props.put("edgeType", type);
        props.put("indoor", false);
        props.put("bidirectional", true);
        props.put("weightMode", mode);
        if (weights != null) props.put("weights", weights);
        return feature(id, "LineString", coordinates, props);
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

    private static Map<String, Object> pointWithId(Snapshot snapshot, UUID editorId) {
        return features(snapshot).stream().filter(feature -> "Point".equals(map(feature.get("geometry")).get("type")))
                .filter(feature -> editorId.toString().equals(metadata(feature).get("editorId")))
                .findFirst().orElseThrow();
    }

    private static long nodeId(Map<String, Object> point) {
        return ((Number) metadata(point).get("nodeId")).longValue();
    }

    private static long segmentId(Snapshot snapshot, UUID featureId) {
        var line = features(snapshot).stream().filter(feature -> featureId.toString().equals(metadata(feature).get("featureId")))
                .findFirst().orElseThrow();
        return ((Number) ((List<?>) metadata(line).get("segmentEdgeIds")).getFirst()).longValue();
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> map(Object raw) { return (Map<String, Object>) raw; }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> features(Snapshot snapshot) {
        return (List<Map<String, Object>>) snapshot.geojson().get("features");
    }
}
