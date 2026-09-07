package com.honggwart.map.domain.layer;

import static com.honggwart.map.domain.layer.dto.LayerDtos.*;
import static org.assertj.core.api.Assertions.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import com.honggwart.map.domain.layer.application.LayerWorkspaceService;
import com.honggwart.map.global.exception.CustomException;
import com.honggwart.map.global.exception.ErrorCode;
import com.honggwart.map.helper.IntegrationTest;

class LayerWorkspaceServiceTest extends IntegrationTest {
    @Autowired LayerWorkspaceService service;

    @Test
    @SuppressWarnings("unchecked")
    void draggingLineVertexMovesSharedNodeAndConflictingRepresentationsAreRejected() {
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        Summary layer = service.create(new CreateRequest("동기화-"+suffix, "SYNC-"+suffix,
                "동기화동-"+suffix, "B1", -1));
        try {
            UUID pointId=UUID.randomUUID(), lineId=UUID.randomUUID();
            Map<String,Object> point=feature(pointId,"Point",List.of(126.925,37.551),new LinkedHashMap<>(Map.of(
                    "name","B1 검색점","nodeType","POI","searchable",true)));
            Map<String,Object> line=feature(lineId,"LineString",List.of(List.of(126.925,37.551),List.of(126.926,37.552)),new LinkedHashMap<>());
            Snapshot first=service.saveSnapshot(layer.id(),new SnapshotRequest(layer.revision(),collection(point,line),List.of()));

            List<Map<String,Object>> features=(List<Map<String,Object>>)first.geojson().get("features");
            Map<String,Object> normalizedPoint=features.stream().filter(f->"Point".equals(map(f.get("geometry")).get("type")))
                    .filter(f->"B1 검색점".equals(map(f.get("properties")).get("name"))).findFirst().orElseThrow();
            Map<String,Object> normalizedLine=features.stream().filter(f->"LineString".equals(map(f.get("geometry")).get("type"))).findFirst().orElseThrow();
            ((List<List<Double>>)map(normalizedLine.get("geometry")).get("coordinates")).set(0,List.of(126.9255,37.5515));
            Snapshot moved=service.saveSnapshot(layer.id(),new SnapshotRequest(first.revision(),first.geojson(),List.of()));
            Map<String,Object> movedPoint=((List<Map<String,Object>>)moved.geojson().get("features")).stream()
                    .filter(f->Objects.equals(f.get("id"),normalizedPoint.get("id"))).findFirst().orElseThrow();
            assertThat((List<Double>)map(movedPoint.get("geometry")).get("coordinates"))
                    .containsExactly(126.9255,37.5515);

            List<Map<String,Object>> movedFeatures=(List<Map<String,Object>>)moved.geojson().get("features");
            Map<String,Object> movedLine=movedFeatures.stream().filter(f->"LineString".equals(map(f.get("geometry")).get("type"))).findFirst().orElseThrow();
            List<List<Double>> movedCoords=(List<List<Double>>)map(movedLine.get("geometry")).get("coordinates");
            movedCoords.add(1,new ArrayList<>(List.of(126.9257,37.5517)));
            Snapshot added=service.saveSnapshot(layer.id(),new SnapshotRequest(moved.revision(),moved.geojson(),List.of()));
            Map<String,Object> addedLine=((List<Map<String,Object>>)added.geojson().get("features")).stream()
                    .filter(f->"LineString".equals(map(f.get("geometry")).get("type"))).findFirst().orElseThrow();
            assertThat((List<?>)map(addedLine.get("geometry")).get("coordinates")).hasSize(3);
            ((List<?>)map(addedLine.get("geometry")).get("coordinates")).remove(1);
            Snapshot removed=service.saveSnapshot(layer.id(),new SnapshotRequest(added.revision(),added.geojson(),List.of()));
            Map<String,Object> removedLine=((List<Map<String,Object>>)removed.geojson().get("features")).stream()
                    .filter(f->"LineString".equals(map(f.get("geometry")).get("type"))).findFirst().orElseThrow();
            assertThat((List<?>)map(removedLine.get("geometry")).get("coordinates")).hasSize(2);

            List<Map<String,Object>> finalFeatures=(List<Map<String,Object>>)removed.geojson().get("features");
            Map<String,Object> p=finalFeatures.stream().filter(f->Objects.equals(f.get("id"),normalizedPoint.get("id"))).findFirst().orElseThrow();
            Map<String,Object> l=finalFeatures.stream().filter(f->"LineString".equals(map(f.get("geometry")).get("type"))).findFirst().orElseThrow();
            map(p.get("geometry")).put("coordinates",List.of(126.9257,37.5517));
            ((List<List<Double>>)map(l.get("geometry")).get("coordinates")).set(0,List.of(126.9258,37.5518));
            assertThatThrownBy(()->service.saveSnapshot(layer.id(),new SnapshotRequest(removed.revision(),removed.geojson(),List.of())))
                    .isInstanceOf(CustomException.class)
                    .extracting(e->((CustomException)e).getErrorCode()).isEqualTo(ErrorCode.LAYER_VALIDATION);
        } finally {
            Summary current=service.list().stream().filter(l->l.id()==layer.id()).findFirst().orElse(null);
            if(current!=null) service.delete(layer.id(),new DeleteRequest(current.name(),current.revision()));
        }
    }

    private static Map<String,Object> collection(Map<String,Object>... features) {
        Map<String,Object> out=new LinkedHashMap<>(); out.put("type","FeatureCollection"); out.put("features",new ArrayList<>(List.of(features))); return out;
    }
    private static Map<String,Object> feature(UUID id,String type,Object coordinates,Map<String,Object> properties) {
        Map<String,Object> geometry=new LinkedHashMap<>(); geometry.put("type",type); geometry.put("coordinates",coordinates);
        Map<String,Object> out=new LinkedHashMap<>(); out.put("type","Feature"); out.put("id",id.toString()); out.put("properties",properties); out.put("geometry",geometry); return out;
    }
    @SuppressWarnings("unchecked") private static Map<String,Object> map(Object value){return (Map<String,Object>)value;}
}
