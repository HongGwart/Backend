package com.honggwart.map.domain.layer;

import static com.honggwart.map.domain.layer.dto.LayerDtos.*;
import static org.assertj.core.api.Assertions.*;

import com.honggwart.map.domain.graph.application.AdminEdgeService;
import com.honggwart.map.domain.graph.dao.EdgeRepository;
import com.honggwart.map.domain.graph.domain.EdgeType;
import com.honggwart.map.domain.graph.domain.WeightMode;
import com.honggwart.map.domain.layer.application.LayerWorkspaceService;
import com.honggwart.map.domain.layer.domain.LayerKind;
import com.honggwart.map.domain.node.dao.NodeRepository;
import com.honggwart.map.global.exception.CustomException;
import com.honggwart.map.global.exception.ErrorCode;
import com.honggwart.map.helper.IntegrationTest;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

class SharedWorkspaceServiceTest extends IntegrationTest {
    @Autowired LayerWorkspaceService service;
    @Autowired NodeRepository nodes;
    @Autowired EdgeRepository edges;
    @Autowired AdminEdgeService adminEdges;

    @Test
    void mixedDrawingPersistsActualLocationAndNeverSnapsAcrossBuildings() {
        String key = UUID.randomUUID().toString();
        Summary layer = service.create(new CreateRequest("mixed-"+key,"G-"+key,"G "+key,"4",4,
                LayerKind.FLOOR_PLAN,List.of(new LocationInput("H-"+key,"H "+key,"1",1))));
        try {
            Location h = layer.locations().stream().filter(l -> l.floor().equals("1")).findFirst().orElseThrow();
            UUID hId = UUID.randomUUID(), lineId = UUID.randomUUID();
            Map<String,Object> hPoint = point(hId,126.92,37.55,new NodeLocation(h.buildingNodeId(),"1",1));
            Map<String,Object> line = line(lineId,List.of(List.of(126.92,37.55),List.of(126.921,37.551)),new LinkedHashMap<>(),"AUTO",null);
            Snapshot saved = service.saveSnapshot(layer.id(),v2(layer.revision(),collection(hPoint,line),layer.defaultLocation(),Map.of()));
            assertThat(saved.locations()).containsExactlyElementsOf(layer.locations());
            assertThat(points(saved)).hasSize(3); // same coordinate, different actual building
            var persistedH = nodes.findByLayerIdAndEditorId(layer.id(),hId).orElseThrow();
            assertThat(persistedH.getFloor()).isEqualTo("1");
            assertThat(persistedH.getParentNode().getId()).isEqualTo(h.buildingNodeId());
            assertThat(service.list(null)).noneMatch(s -> s.id()==layer.id());
            assertError(() -> service.snapshot(layer.id(),null),ErrorCode.LAYER_VALIDATION);
            assertError(() -> service.saveSnapshot(layer.id(),new SnapshotRequest(saved.revision(),saved.geojson(),List.of())),ErrorCode.LAYER_VALIDATION);
            map(pointWithId(saved,hId).get("properties")).remove("location");
            Snapshot repeated = service.saveSnapshot(layer.id(),v2(saved.revision(),saved.geojson(),layer.defaultLocation(),Map.of()));
            assertThat(map(map(pointWithId(repeated,hId).get("properties")).get("location"))).containsEntry("buildingNodeId",h.buildingNodeId());
        } finally { delete(layer.id()); }
    }

    @Test
    void sharedReferenceKeepsIdentityAndManualCostAndInvalidatesOnEndpointMove() {
        Summary floor = floor("A", "2", 2), shared = shared();
        UUID entranceId=UUID.randomUUID(), localId=UUID.randomUUID(), lineId=UUID.randomUUID();
        try {
            Snapshot building = service.saveSnapshot(floor.id(),v2(floor.revision(),collection(point(entranceId,126.92,37.55,floor.defaultLocation())),floor.defaultLocation(),Map.of()));
            long entranceNodeId = nodeId(pointWithId(building,entranceId));
            Map<String,Object> meta = new LinkedHashMap<>();
            meta.put("vertexRefs",List.of(Map.of("nodeId",entranceNodeId,"ownerLayerId",floor.id()),Map.of("editorId",localId.toString())));
            Map<String,Object> connection = line(lineId,List.of(List.of(126.92,37.55),List.of(126.921,37.551)),meta,"MANUAL",List.of(23.5));
            map(connection.get("properties")).put("edgeType","STAIR");
            map(connection.get("properties")).put("indoor",false);
            Snapshot saved = service.saveSnapshot(shared.id(),v2(shared.revision(),collection(point(localId,126.921,37.551,shared.defaultLocation()),connection),shared.defaultLocation(),Map.of(floor.id(),building.revision())));
            assertThat(points(saved)).hasSize(1); assertThat(saved.references()).hasSize(1);
            long edgeId = segmentId(saved);
            Snapshot repeated = service.saveSnapshot(shared.id(),v2(saved.revision(),saved.geojson(),shared.defaultLocation(),saved.referenceRevisions()));
            assertThat(segmentId(repeated)).isEqualTo(edgeId);
            assertThat(edges.findById(edgeId).orElseThrow().getWeight()).isEqualTo(23.5);
            assertThat(nodes.findById(entranceNodeId).orElseThrow().getLayer().getId()).isEqualTo(floor.id());
            assertError(() -> service.delete(floor.id(),new DeleteRequest(floor.name(),building.revision(),2)),ErrorCode.LAYER_VALIDATION);
            assertError(() -> adminEdges.saveEdge(null,entranceNodeId,nodeId(points(repeated).getFirst()),1,EdgeType.OUTDOOR_PATH,false,true,Map.of()),ErrorCode.MANAGED_BY_LAYER);
            Snapshot currentBuilding = service.snapshot(floor.id());
            assertThat(currentBuilding.referenceRevisions()).containsEntry(shared.id(),repeated.revision());
            map(pointWithId(currentBuilding,entranceId).get("geometry")).put("coordinates",List.of(126.922,37.552));
            Snapshot moved = service.saveSnapshot(floor.id(),v2(currentBuilding.revision(),currentBuilding.geojson(),floor.defaultLocation(),currentBuilding.referenceRevisions()));
            Snapshot refreshed = service.snapshot(shared.id());
            assertThat(refreshed.revision()).isEqualTo(repeated.revision()+1);
            assertThat(edges.findById(edgeId).orElseThrow().getWeight()).isEqualTo(23.5);
            assertThat(edges.findById(edgeId).orElseThrow().getWeightMode()).isEqualTo(WeightMode.MANUAL);
            assertError(() -> service.saveSnapshot(shared.id(),v2(repeated.revision(),repeated.geojson(),shared.defaultLocation(),repeated.referenceRevisions())),ErrorCode.LAYER_CONFLICT);
            assertThat(refreshed.referenceRevisions()).containsEntry(floor.id(),moved.revision());
            assertThat(map(refreshed.references().getFirst().get("geometry")).get("coordinates")).isEqualTo(List.of(126.922,37.552));
            // Removing a reference from a shared snapshot only removes its owned edge.
            Snapshot cleared = service.saveSnapshot(shared.id(),v2(refreshed.revision(),collection(points(refreshed).getFirst()),shared.defaultLocation(),refreshed.referenceRevisions()));
            assertThat(cleared.references()).isEmpty(); assertThat(nodes.existsById(entranceNodeId)).isTrue();
        } finally { delete(shared.id()); delete(floor.id()); }
    }

    @Test
    void incomingOwnerRevisionIsRequiredAndLegacyCannotBypassTheDependency() {
        Summary floor = floor("A","1",1), shared = shared();
        UUID entranceId=UUID.randomUUID(), localId=UUID.randomUUID(), lineId=UUID.randomUUID();
        try {
            Snapshot isolated = service.saveSnapshot(floor.id(),v2(floor.revision(),
                    collection(point(entranceId,126.92,37.55,floor.defaultLocation())),floor.defaultLocation(),Map.of()));
            assertThat(service.list(null)).anyMatch(layer -> layer.id()==floor.id());
            Map<String,Object> meta = Map.of("vertexRefs",List.of(
                    Map.of("nodeId",nodeId(pointWithId(isolated,entranceId)),"ownerLayerId",floor.id()),
                    Map.of("editorId",localId.toString())));
            Snapshot linked = service.saveSnapshot(shared.id(),v2(shared.revision(),collection(
                    point(localId,126.921,37.551,shared.defaultLocation()),
                    line(lineId,List.of(List.of(126.92,37.55),List.of(126.921,37.551)),meta,"AUTO",null)),
                    shared.defaultLocation(),Map.of(floor.id(),isolated.revision())));
            long edgeId=segmentId(linked); double initialWeight=edges.findById(edgeId).orElseThrow().getWeight();
            Snapshot source = service.snapshot(floor.id());
            assertThat(source.references()).isEmpty();
            assertThat(source.referenceRevisions()).containsExactlyEntriesOf(Map.of(shared.id(),linked.revision()));
            assertThat(service.list(null)).noneMatch(layer -> layer.id()==floor.id());
            assertError(() -> service.snapshot(floor.id(),null),ErrorCode.LAYER_VALIDATION);
            assertError(() -> service.saveSnapshot(floor.id(),new SnapshotRequest(source.revision(),source.geojson(),List.of())),ErrorCode.LAYER_VALIDATION);
            assertError(() -> service.saveSnapshot(floor.id(),v2(source.revision(),source.geojson(),floor.defaultLocation(),Map.of())),ErrorCode.LAYER_CONFLICT);
            assertError(() -> service.saveSnapshot(floor.id(),v2(source.revision(),source.geojson(),floor.defaultLocation(),Map.of(shared.id(),linked.revision()-1))),ErrorCode.LAYER_CONFLICT);
            assertThat(service.snapshot(floor.id()).revision()).isEqualTo(source.revision());
            assertThat(service.snapshot(shared.id()).revision()).isEqualTo(linked.revision());
            assertThat(edges.findById(edgeId).orElseThrow().getWeight()).isEqualTo(initialWeight);

            Summary renamed=service.rename(shared.id(),new RenameRequest(shared.name()+" updated",linked.revision(),2));
            assertError(() -> service.saveSnapshot(floor.id(),v2(source.revision(),source.geojson(),floor.defaultLocation(),source.referenceRevisions())),ErrorCode.LAYER_CONFLICT);
            Snapshot latest=service.snapshot(floor.id());
            assertThat(latest.referenceRevisions()).containsEntry(shared.id(),renamed.revision());
            map(pointWithId(latest,entranceId).get("geometry")).put("coordinates",List.of(126.925,37.555));
            Snapshot moved=service.saveSnapshot(floor.id(),v2(latest.revision(),latest.geojson(),floor.defaultLocation(),latest.referenceRevisions()));
            assertThat(moved.revision()).isEqualTo(latest.revision()+1);
            assertThat(moved.referenceRevisions()).containsEntry(shared.id(),renamed.revision()+1);
            assertThat(edges.findById(edgeId).orElseThrow().getWeight()).isGreaterThan(initialWeight);

            Snapshot latestShared=service.snapshot(shared.id());
            assertError(() -> service.saveSnapshot(shared.id(),v2(latestShared.revision(),
                    collection(points(latestShared).getFirst()),shared.defaultLocation(),Map.of())),ErrorCode.LAYER_CONFLICT);
            Snapshot disconnected=service.saveSnapshot(shared.id(),v2(latestShared.revision(),
                    collection(points(latestShared).getFirst()),shared.defaultLocation(),latestShared.referenceRevisions()));
            assertThat(disconnected.referenceRevisions()).isEmpty();
            assertThat(service.snapshot(floor.id()).referenceRevisions()).isEmpty();
            assertThat(service.list(null)).anyMatch(layer -> layer.id()==floor.id());
        } finally { delete(shared.id()); delete(floor.id()); }
    }

    @Test
    void ownedAutoEdgeKeepsIdAndRecomputesDistance() {
        Summary layer = floor("A","1",1); UUID a=UUID.randomUUID(),b=UUID.randomUUID(),lineId=UUID.randomUUID();
        try {
            Map<String,Object> meta = Map.of("vertexNodeIds",List.of(a.toString(),b.toString()));
            Snapshot first=service.saveSnapshot(layer.id(),v2(layer.revision(),collection(
                    point(a,126.92,37.55,layer.defaultLocation()),point(b,126.921,37.551,layer.defaultLocation()),
                    line(lineId,List.of(List.of(126.92,37.55),List.of(126.921,37.551)),meta,"AUTO",null)),layer.defaultLocation(),Map.of()));
            long edgeId=segmentId(first); double initial=edges.findById(edgeId).orElseThrow().getWeight();
            map(pointWithId(first,b).get("geometry")).put("coordinates",List.of(126.922,37.552));
            Snapshot moved=service.saveSnapshot(layer.id(),v2(first.revision(),first.geojson(),layer.defaultLocation(),Map.of()));
            assertThat(segmentId(moved)).isEqualTo(edgeId);
            assertThat(edges.findById(edgeId).orElseThrow().getWeight()).isGreaterThan(initial);
        } finally { delete(layer.id()); }
    }

    @Test
    void sameOwnerOnlySnapsWithinSelectedActualFloorAndInvalidLocationsRollback() {
        Summary layer=floor("A","1",1); UUID id=UUID.randomUUID();
        try {
            Snapshot first=service.saveSnapshot(layer.id(),v2(layer.revision(),collection(point(id,126.92,37.55,layer.defaultLocation())),layer.defaultLocation(),Map.of()));
            map(pointWithId(first,id).get("properties")).put("location",Map.of("buildingNodeId",layer.buildingNodeId(),"floor","99","floorOrder",99));
            assertError(() -> service.saveSnapshot(layer.id(),v2(first.revision(),first.geojson(),layer.defaultLocation(),Map.of())),ErrorCode.LAYER_VALIDATION);
            assertThat(service.snapshot(layer.id()).revision()).isEqualTo(first.revision());
            assertThat(nodes.findByLayerIdAndEditorId(layer.id(),id).orElseThrow().getFloor()).isEqualTo("1");
        } finally { delete(layer.id()); }
    }

    private Summary floor(String building,String floor,int order) {
        String key=UUID.randomUUID().toString(); return service.create(new CreateRequest("test-"+key,building+key,building+key,floor,order));
    }
    private Summary shared() { return service.create(new CreateRequest("shared-"+UUID.randomUUID(),null,null,null,null,LayerKind.SHARED_PATHS,null)); }
    private void delete(long layerId) { Summary summary=service.list().stream().filter(s -> s.id()==layerId).findFirst().orElse(null); if(summary!=null) service.delete(layerId,new DeleteRequest(summary.name(),summary.revision(),2)); }
    private static SnapshotRequest v2(long revision,Map<String,Object> geojson,NodeLocation location,Map<Long,Long> refs) { return new SnapshotRequest(revision,geojson,List.of(),2,location,refs); }
    private static Map<String,Object> point(UUID id,double lng,double lat,NodeLocation location) {
        Map<String,Object> loc=new LinkedHashMap<>(); loc.put("buildingNodeId",location.buildingNodeId()); loc.put("floor",location.floor()); loc.put("floorOrder",location.floorOrder());
        Map<String,Object> props=new LinkedHashMap<>(); props.put("nodeType","WAYPOINT"); props.put("searchable",false); props.put("location",loc);
        props.put("overlayable",Map.of("kind","node","editorId",id.toString())); return feature(id,"Point",List.of(lng,lat),props);
    }
    private static Map<String,Object> line(UUID id,Object coordinates,Map<String,Object> metadata,String mode,List<Double> weights) {
        Map<String,Object> meta=new LinkedHashMap<>(metadata); meta.put("featureId",id.toString());
        Map<String,Object> props=new LinkedHashMap<>(); props.put("overlayable",meta); props.put("weightMode",mode); if(weights!=null)props.put("weights",weights);
        return feature(id,"LineString",coordinates,props);
    }
    private static Map<String,Object> feature(UUID id,String type,Object coordinates,Map<String,Object> props) {
        Map<String,Object> geometry=new LinkedHashMap<>(); geometry.put("type",type); geometry.put("coordinates",coordinates);
        Map<String,Object> f=new LinkedHashMap<>(); f.put("id",id.toString()); f.put("type","Feature"); f.put("properties",props); f.put("geometry",geometry); return f;
    }
    @SafeVarargs private static Map<String,Object> collection(Map<String,Object>... features) { return new LinkedHashMap<>(Map.of("type","FeatureCollection","features",new ArrayList<>(List.of(features)))); }
    @SuppressWarnings("unchecked") private static Map<String,Object> map(Object o) { return (Map<String,Object>)o; }
    @SuppressWarnings("unchecked") private static List<Map<String,Object>> features(Snapshot s) { return (List<Map<String,Object>>)s.geojson().get("features"); }
    private static List<Map<String,Object>> points(Snapshot s) { return features(s).stream().filter(f -> "Point".equals(map(f.get("geometry")).get("type"))).toList(); }
    private static Map<String,Object> pointWithId(Snapshot s,UUID id) { return points(s).stream().filter(f -> f.get("id").equals(id.toString())).findFirst().orElseThrow(); }
    private static long nodeId(Map<String,Object> point) { return ((Number)map(map(point.get("properties")).get("overlayable")).get("nodeId")).longValue(); }
    private static long segmentId(Snapshot s) { var line=features(s).stream().filter(f -> "LineString".equals(map(f.get("geometry")).get("type"))).findFirst().orElseThrow(); return ((Number)((List<?>)map(map(line.get("properties")).get("overlayable")).get("segmentEdgeIds")).getFirst()).longValue(); }
    private static void assertError(Runnable task,ErrorCode code) { assertThatThrownBy(task::run).isInstanceOf(CustomException.class).extracting(e -> ((CustomException)e).getErrorCode()).isEqualTo(code); }
}
