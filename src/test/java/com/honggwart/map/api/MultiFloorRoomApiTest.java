package com.honggwart.map.api;

import static org.assertj.core.api.Assertions.*;

import com.honggwart.map.domain.place.api.AdminPlaceController.ChangeRequest;
import com.honggwart.map.domain.place.application.PlaceCommands.*;
import com.honggwart.map.domain.place.importer.PlaceMappingManifest;
import com.honggwart.map.helper.IntegrationTest;
import java.net.URI;
import java.net.http.*;
import java.time.Duration;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Real HTTP + disposable PostgreSQL/Elasticsearch; no service, index or routing mocks. */
@SpringBootTest(webEnvironment=SpringBootTest.WebEnvironment.RANDOM_PORT, properties={
        "app.places.enabled=true",
        "app.places.search-retry-delay-ms=3600000",
        "honggwart.admin.api-key=multifloor-test-only",
        "spring.flyway.placeholders.remove_seed_data=true"
})
@DirtiesContext(classMode=DirtiesContext.ClassMode.AFTER_CLASS)
class MultiFloorRoomApiTest extends IntegrationTest {
    private static final UUID BUILDING=new UUID(0,300), ROOM=new UUID(0,301), OLD_ROOM=new UUID(0,302);
    private static final JsonMapper JSON=JsonMapper.builder().build();
    @Value("${local.server.port}") int port;
    @Autowired JdbcTemplate jdbc;

    @Test
    void reviewedMergeAcrossFloorsSupportsSearchDetailsAndRoutingWithoutInventingAFloorConnection() throws Exception {
        physicalFixture();
        List<Map<String,Object>> originalNodes=jdbc.queryForList("select * from node order by id");
        List<Map<String,Object>> originalEdges=jdbc.queryForList("select * from edge order by id");
        try (HttpClient client=HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build()) {
            // Initialize the same search indices the deployed API uses before exercising incremental updates.
            request(client,"POST","/api/admin/index/reindex",null,200);
            PlaceChange building=new PlaceChange(BUILDING,null,"BUILDING","T동",null,null,null,null,true,"ACTIVE",
                    List.of(member(100,"BUILDING_ANCHOR",true)),List.of("T"),null);
            request(client,"POST","/api/admin/places/changes",
                    new ChangeRequest(new ChangeSet(List.of(building,
                            room(ROOM,null,"1",1,"ACTIVE",member(101,"ROOM_DOOR",true)),
                            room(OLD_ROOM,null,"B1",-1,"ACTIVE",member(102,"ROOM_DOOR",true)))),
                            Map.of(10L,0L,11L,0L)),200);
            assertThat(search(client)).hasSize(2);

            PlaceChange merged=room(ROOM,0L,"1",1,"ACTIVE",
                    member(101,"ROOM_DOOR",true),member(102,"ROOM_DOOR",false));
            PlaceChange archived=room(OLD_ROOM,0L,"B1",-1,"ARCHIVED");
            // Including both layers is insufficient if the previous owner is not explicitly changed.
            JsonNode theft=request(client,"POST","/api/admin/places/changes",
                    new ChangeRequest(new ChangeSet(List.of(merged)),Map.of(10L,1L,11L,1L)),409);
            assertThat(theft.at("/error/code").asString()).isEqualTo("PLACE_CONFLICT");
            JsonNode missingLayer=request(client,"POST","/api/admin/places/changes",
                    new ChangeRequest(new ChangeSet(List.of(merged,archived)),Map.of(10L,1L)),409);
            assertThat(missingLayer.at("/error/code").asString()).isEqualTo("LAYER_CONFLICT");

            JsonNode diagnosis=request(client,"GET","/api/admin/places/migration/diagnostics",null,200);
            assertThat(diagnosis.path("crossFloorRoomCandidates").size()).isEqualTo(1);
            assertThat(diagnosis.at("/crossFloorRoomCandidates/0/mapped_as_one_room").asBoolean()).isFalse();
            PlaceMappingManifest manifest=new PlaceMappingManifest(UUID.randomUUID(),1,
                    diagnosis.path("baselineFingerprint").asString(),new ChangeSet(List.of(merged,archived)),
                    Map.of(10L,1L,11L,1L),Map.of(ROOM,"두 층의 문이 같은 011호임을 명시한 합성 검수 fixture"));
            JsonNode preview=request(client,"POST","/api/admin/places/migration/preview",manifest,200);
            assertThat(preview.path("outcome").asString()).isEqualTo("PREVIEW");
            assertThat(preview.at("/diagnostics/invalidMemberships").size()).isZero();
            assertThat(search(client)).hasSize(2);
            assertThat(detail(client,ROOM).path("entrances").size()).isEqualTo(1);

            JsonNode applied=request(client,"POST","/api/admin/places/migration/apply",manifest,200);
            assertThat(applied.path("outcome").asString()).isEqualTo("APPLIED");
            assertThat(applied.at("/diagnostics/crossFloorRoomCandidates/0/mapped_as_one_room").asBoolean()).isTrue();
            assertThat(request(client,"POST","/api/admin/places/migration/apply",manifest,200)
                    .path("outcome").asString()).isEqualTo("ALREADY_APPLIED");
            assertThat(jdbc.queryForList("select * from node order by id")).isEqualTo(originalNodes);
            assertThat(jdbc.queryForList("select * from edge order by id")).isEqualTo(originalEdges);
            assertThat(jdbc.queryForList("select revision from map_layer order by id",Long.class)).containsExactly(2L,2L);

            List<JsonNode> hits=search(client);
            assertThat(hits).singleElement().satisfies(hit-> {
                assertThat(hit.path("placeId").asString()).isEqualTo(ROOM.toString());
                assertThat(hit.path("nodeId").asLong()).isEqualTo(101);
                assertThat(hit.path("entranceCount").asInt()).isEqualTo(2);
            });
            JsonNode detail=detail(client,ROOM);
            assertThat(detail.path("floor").asString()).isEqualTo("1");
            assertThat(detail.path("accessFloors")).isEqualTo(JSON.readTree(
                    "[{\"floor\":\"B1\",\"floorOrder\":-1},{\"floor\":\"1\",\"floorOrder\":1}]"));
            assertThat(detail.at("/entrances/0/floor").asString()).isEqualTo("1");
            assertThat(detail.at("/entrances/1/floor").asString()).isEqualTo("B1");
            JsonNode batch=request(client,"GET","/api/places?placeIds="+ROOM+","+OLD_ROOM,null,200);
            assertThat(batch.at("/items/0/accessFloors")).isEqualTo(detail.path("accessFloors"));
            assertThat(batch.at("/items/1/status").asString()).isEqualTo("ARCHIVED");
            assertThat(batch.at("/items/1/accessFloors").size()).isZero();
            JsonNode physical=request(client,"GET","/api/nodes/102",null,200);
            assertThat(physical.path("placeId").asString()).isEqualTo(ROOM.toString());
            assertThat(physical.path("floor").asString()).isEqualTo("B1");
            assertThat(physical.path("entrances").size()).isEqualTo(2);
            JsonNode info=request(client,"GET","/api/nodes/102/place-info",null,200);
            assertThat(info.path("floor").asString()).isEqualTo("B1");
            assertThat(info.path("placeId").asString()).isEqualTo(ROOM.toString());
            JsonNode infos=request(client,"GET","/api/place-infos?nodeIds=102,101",null,200);
            assertThat(infos.at("/items/0/floor").asString()).isEqualTo("B1");
            assertThat(infos.at("/items/1/floor").asString()).isEqualTo("1");

            // Each mode uses the reachable door on the endpoint's actual floor, in either direction.
            assertRoutes(request(client,"GET","/api/route?fromPlaceId="+ROOM+"&toNodeId=111",null,200),"from",101,"1");
            assertRoutes(request(client,"GET","/api/route?fromPlaceId="+ROOM+"&toNodeId=112",null,200),"from",102,"B1");
            assertRoutes(request(client,"GET","/api/route?fromNodeId=112&toPlaceId="+ROOM,null,200),"to",102,"B1");
            // Legacy mapped node references also select the logical room, retaining the documented contract.
            assertRoutes(request(client,"GET","/api/route?fromNodeId=101&toNodeId=112",null,200),"from",102,"B1");
            JsonNode same=request(client,"GET","/api/route?fromNodeId=101&toNodeId=102",null,200);
            assertThat(same.path("status").asString()).isEqualTo("SAME_PLACE");
            assertThat(same.path("routes").size()).isZero();
            assertThat(same.at("/summary/distanceMeters").asDouble()).isZero();
            JsonNode disconnected=request(client,"GET","/api/route?fromNodeId=111&toNodeId=112",null,404);
            assertThat(disconnected.at("/error/code").asString()).isEqualTo("ROUTE_NOT_FOUND");
            assertThat(request(client,"GET","/api/route?fromPlaceId="+OLD_ROOM+"&toNodeId=112",null,409)
                    .at("/error/code").asString()).isEqualTo("PLACE_INACTIVE");

            JsonNode stale=request(client,"POST","/api/admin/places/changes",
                    new ChangeRequest(new ChangeSet(List.of(merged)),Map.of(10L,2L,11L,2L)),409);
            assertThat(stale.at("/error/code").asString()).isEqualTo("PLACE_CONFLICT");
            assertThat(detail(client,ROOM).path("version").asLong()).isEqualTo(1);
        }
    }

    private void physicalFixture() {
        jdbc.execute("""
                insert into node(id,name,display_name,node_type,parent_node_id,floor,floor_order,room_number,lat,lng,searchable) values
                (100,'T동','T동','SYMBOLIC',null,'0',0,null,0,0,true),
                (101,'T011 1층 문','T동 011호','POI',100,'1',1,'011',37.55,126.92,true),
                (102,'T011 지하 문','T동 011호','POI',100,'B1',-1,'011',37.551,126.92,true),
                (111,'1층 복도','1층 복도','WAYPOINT',100,'1',1,null,37.5501,126.92,false),
                (112,'지하 복도','지하 복도','WAYPOINT',100,'B1',-1,null,37.5511,126.92,false)
                """);
        jdbc.execute("""
                insert into map_layer(id,name,building_node_id,floor,floor_order,revision) values
                (10,'T1',100,'1',1,0),(11,'TB1',100,'B1',-1,0)
                """);
        jdbc.execute("update node set layer_id=10 where id in (101,111)");
        jdbc.execute("update node set layer_id=11 where id in (102,112)");
        jdbc.execute("""
                insert into edge(from_node_id,to_node_id,weight,edge_type,is_indoor) values
                (101,111,10,'CORRIDOR',true),(102,112,12,'CORRIDOR',true)
                """);
    }
    private static MemberInput member(long id,String role,boolean primary) {
        return new MemberInput(id,null,role,primary);
    }
    private static PlaceChange room(UUID id,Long version,String floor,int order,String status,MemberInput... members) {
        return new PlaceChange(id,version,"ROOM","T동 011호",BUILDING,floor,order,"011",true,status,List.of(members),List.of(),null);
    }
    private List<JsonNode> search(HttpClient client) throws Exception {
        List<JsonNode> result=new ArrayList<>();
        request(client,"GET","/api/search/autocomplete?q=T011&limit=10",null,200).path("suggestions").forEach(result::add);
        return result;
    }
    private JsonNode detail(HttpClient client,UUID id) throws Exception {
        return request(client,"GET","/api/places/"+id,null,200);
    }
    private static void assertRoutes(JsonNode response,String endpoint,long door,String floor) {
        assertThat(response.path("status").asString()).isEqualTo("ROUTES_FOUND");
        assertThat(response.path("routes").size()).isEqualTo(3);
        response.path("routes").forEach(route-> {
            assertThat(route.path(endpoint).path("usedNodeId").asLong()).isEqualTo(door);
            assertThat(route.path(endpoint).path("placeId").asString()).isEqualTo(ROOM.toString());
            assertThat(route.path(endpoint).path("multiEntrance").asBoolean()).isTrue();
            route.path("polyline").forEach(point->assertThat(point.path("floor").asString()).isEqualTo(floor));
            assertThat(route.at("/summary/distanceMeters").asDouble()).isPositive();
        });
    }
    private JsonNode request(HttpClient client,String method,String path,Object body,int expected) throws Exception {
        var request=HttpRequest.newBuilder(URI.create("http://127.0.0.1:"+port+path)).timeout(Duration.ofSeconds(60))
                .header("X-Honggwart-Admin-Key","multifloor-test-only").header("Content-Type","application/json")
                .method(method,body==null?HttpRequest.BodyPublishers.noBody():HttpRequest.BodyPublishers.ofString(JSON.writeValueAsString(body)))
                .build();
        var response=client.send(request,HttpResponse.BodyHandlers.ofString());
        assertThat(response.statusCode()).as("%s %s: %s",method,path,response.body()).isEqualTo(expected);
        return JSON.readTree(response.body());
    }
}
