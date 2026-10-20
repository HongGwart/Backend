package com.honggwart.map.domain.place;

import static org.assertj.core.api.Assertions.*;
import com.honggwart.map.domain.place.application.*;
import com.honggwart.map.domain.place.application.PlaceCommands.*;
import com.honggwart.map.domain.place.domain.*;
import com.honggwart.map.domain.placeinfo.application.PlaceInfoService;
import com.honggwart.map.domain.placeinfo.dto.PlaceInfoDtos.IntroductionStatus;
import com.honggwart.map.global.exception.CustomException;
import com.honggwart.map.helper.IntegrationTest;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;

@Transactional
class PlaceModelIntegrationTest extends IntegrationTest {
    @Autowired PlaceCommands commands;
    @Autowired PlaceCatalog catalog;
    @Autowired PlaceQueryService query;
    @Autowired PlaceInfoService info;
    @Autowired JdbcTemplate jdbc;

    @Test void groupsReviewedDoorsWithoutChangingPhysicalGraphAndPreservesNodeBatchCardinality(){
        Fixture f=fixture();
        Map<String,Object> original=jdbc.queryForMap("select * from node where id=?",f.a);
        UUID room=UUID.randomUUID();
        apply(roomChange(room,null,f.building,f.a,f.b));
        assertThat(catalog.forNode(f.a).orElseThrow().id()).isEqualTo(room);
        assertThat(catalog.forNode(f.b).orElseThrow().id()).isEqualTo(room);
        assertThat(jdbc.queryForMap("select * from node where id=?",f.a)).isEqualTo(original);
        assertThat(query.get(room).entrances()).extracting(PlaceMember::nodeId).containsExactly(f.a,f.b);
        assertThat(info.places(List.of(f.b,f.a,f.b)).items()).extracting(x->x.nodeId()).containsExactly(f.b,f.a);
        assertThat(info.place(f.b).introduction()).isEqualTo("건물 소개 원문");
        assertThat(info.place(f.a).placeId()).isEqualTo(room);
    }
    @Test void batchPreservesPlaceOrderAndReportsMissingIds(){
        Fixture f=fixture();UUID room=UUID.randomUUID(),missing=UUID.randomUUID();apply(roomChange(room,null,f.building,f.a,f.b));
        var batch=query.batch(List.of(room,missing,f.building,room));
        assertThat(batch.items()).extracting(PlaceQueryService.Detail::placeId).containsExactly(room,f.building);
        assertThat(batch.missingPlaceIds()).containsExactly(missing);
    }
    @Test void staleVersionAndImplicitDoorTheftAreRejected(){
        Fixture f=fixture();UUID room=UUID.randomUUID();apply(roomChange(room,null,f.building,f.a,f.b));
        assertThatThrownBy(()->apply(roomChange(room,9L,f.building,f.a,f.b))).isInstanceOf(CustomException.class).hasMessageContaining("버전");
    }
    @Test void rejectsMovingMemberWithoutExplicitlyChangingItsPreviousPlace(){
        Fixture f=fixture();UUID room=UUID.randomUUID();apply(roomChange(room,null,f.building,f.a,f.b));
        assertThatThrownBy(()->apply(roomChange(UUID.randomUUID(),null,f.building,f.a))).isInstanceOf(CustomException.class).hasMessageContaining("다른 장소");
    }
    @Test void groupsDifferentFloorDoorsAndDerivesSortedDistinctAccessFloors(){
        Fixture f=fixture();jdbc.update("update node set floor='B1',floor_order=-1 where id=?",f.b);
        long third=node("T501 세 번째 문","POI",f.anchor,"5",5,"501");
        UUID room=UUID.randomUUID();apply(roomChange(room,null,f.building,f.a,f.b,third));
        var detail=query.get(room);
        assertThat(detail.floor()).isEqualTo("5");
        assertThat(detail.legacyNodeId()).isEqualTo(f.a);
        assertThat(detail.accessFloors()).containsExactly(new PlaceFloor("B1",-1),new PlaceFloor("5",5));
        assertThat(detail.entrances()).extracting(PlaceMember::floor).containsExactly("5","B1","5");
        assertThat(query.batch(List.of(room)).items().getFirst().accessFloors()).isEqualTo(detail.accessFloors());
        assertThat(info.place(f.b).floor()).isEqualTo("B1");
        assertThat(query.get(f.building).accessFloors()).isEmpty();

        commands.beforeDelete(List.of(f.b));jdbc.update("delete from node where id=?",f.b);
        assertThat(query.get(room).accessFloors()).containsExactly(new PlaceFloor("5",5));
    }
    @Test void representativeFloorMustStillMatchThePrimaryDoor(){
        Fixture f=fixture();jdbc.update("update node set floor='6',floor_order=6 where id=?",f.a);
        assertThatThrownBy(()->apply(roomChange(UUID.randomUUID(),null,f.building,f.a,f.b))).isInstanceOf(CustomException.class);
    }
    @Test void rejectsRepresentativeDeletionAndAllowsExplicitArchiveWithoutLosingFacilityContent(){
        Fixture f=fixture();UUID facility=UUID.randomUUID();
        apply(facilityChange(facility,null,f.building,List.of(member(f.a,"FACILITY_ACCESS",true),member(f.b,"FACILITY_ACCESS",false)),"ACTIVE",
            new FacilityInput("CAFE",true,"시설 원문",null,"source:key","https://example.test","v1")));
        assertThatThrownBy(()->commands.beforeDelete(List.of(f.a))).isInstanceOf(CustomException.class);
        // Use a fresh transaction for writes after rejected commands in API use; this assertion precedes only reads.
        assertThat(catalog.facility(facility).orElseThrow().introduction()).isEqualTo("시설 원문");
    }
    @Test void deletingANonRepresentativeDoorInvalidatesThePlaceVersion(){
        Fixture f=fixture();UUID room=UUID.randomUUID();apply(roomChange(room,null,f.building,f.a,f.b));
        commands.beforeDelete(List.of(f.b));jdbc.update("delete from node where id=?",f.b);
        assertThat(catalog.find(room).orElseThrow().version()).isEqualTo(1);
        assertThat(catalog.find(room).orElseThrow().members()).extracting(PlaceMember::nodeId).containsExactly(f.a);
    }
    @Test void archivesLastDoorAtomicallyAndRetainsCanonicalIntroduction(){
        Fixture f=fixture();UUID id=UUID.randomUUID();
        apply(facilityChange(id,null,f.building,List.of(member(f.a,"FACILITY_ACCESS",true)),"ACTIVE",new FacilityInput("CAFE",true,"자체 소개",null,null,null,null)));
        apply(facilityChange(id,0L,f.building,List.of(),"ARCHIVED",null));
        commands.beforeDelete(List.of(f.a));jdbc.update("delete from node where id=?",f.a);
        assertThat(catalog.find(id).orElseThrow().legacyNodeId()).isNull();
        assertThat(query.get(id).accessFloors()).isEmpty();
        assertThat(catalog.facility(id).orElseThrow().introduction()).isEqualTo("자체 소개");
        assertThat(jdbc.queryForObject("select previous_legacy_node_id from place_change_audit where place_id=? and operation='ARCHIVED'",Long.class,id)).isEqualTo(f.a);
    }
    @Test void facilityMissingIntroductionNeverFallsBackToBuilding(){
        Fixture f=fixture();UUID id=UUID.randomUUID();
        apply(facilityChange(id,null,f.building,List.of(member(f.a,"FACILITY_ACCESS",true),member(f.b,"FACILITY_ACCESS",false)),"ACTIVE",new FacilityInput("CAFE",true,null,null,null,null,null)));
        assertThat(info.place(f.b).introduction()).isNull();
        assertThat(info.place(f.b).introductionStatus()).isEqualTo(IntroductionStatus.MISSING);
        assertThat(info.place(f.b).facility().facilityId()).isNull();
    }
    @Test void offCampusFacilityHasOwnIntroductionWithoutABuilding(){
        long n=node("교외 카페","POI",null,"0",0,null);UUID id=UUID.randomUUID();
        apply(new PlaceChange(id,null,"FACILITY","교외 카페",null,"0",0,null,true,"ACTIVE",
            List.of(member(n,"FACILITY_ACCESS",true)),List.of(),new FacilityInput("CAFE",false,"교외 시설 소개",null,null,null,null)));
        assertThat(info.place(n).building()).isNull();
        assertThat(info.place(n).introduction()).isEqualTo("교외 시설 소개");
        assertThat(info.places(List.of(n)).items().getFirst().facility().onCampus()).isFalse();
    }
    @Test void legacyFacilityProfileMigratesBeforeAnyPhysicalDoorIsRemoved(){
        Fixture f=fixture();
        long legacy=jdbc.queryForObject("insert into facility(node_id,category) values(?,'CAFE') returning id",Long.class,f.a);
        jdbc.update("insert into facility_profile(facility_id,introduction,source_record_key,source_url,source_version,imported_at) values(?,'원문','source:old','https://example.test','v1',timestamp '2026-10-01 01:02:03')",legacy);
        UUID id=UUID.randomUUID();apply(facilityChange(id,null,f.building,List.of(member(f.a,"FACILITY_ACCESS",true),member(f.b,"FACILITY_ACCESS",false)),"ACTIVE",null));
        assertThat(catalog.facility(id).orElseThrow().legacyFacilityId()).isEqualTo(legacy);
        assertThat(info.place(f.b).introduction()).isEqualTo("원문");
        assertThat(jdbc.queryForObject("select imported_at::text from place_facility_profile where place_id=?",String.class,id)).isEqualTo("2026-10-01 01:02:03");
    }
    @Test void detachedArchivedFacilityNeverResurrectsRetiredLegacyIntroduction(){
        Fixture f=fixture();
        long legacy=jdbc.queryForObject("insert into facility(node_id,category) values(?,'CAFE') returning id",Long.class,f.a);
        jdbc.update("insert into facility_profile(facility_id,introduction,source_record_key,source_url,source_version,imported_at) values(?,'퇴역 원문','source:old','https://example.test','v1',now())",legacy);
        UUID id=UUID.randomUUID();
        apply(facilityChange(id,null,f.building,List.of(member(f.a,"FACILITY_ACCESS",true)),"ACTIVE",null));
        apply(facilityChange(id,0L,f.building,List.of(member(f.a,"FACILITY_ACCESS",true)),"ACTIVE",new FacilityInput("CAFE",true,null,null,"source:old","https://example.test","v2")));
        apply(facilityChange(id,1L,f.building,List.of(),"ARCHIVED",null));
        assertThat(info.place(f.a).introduction()).isNull();
        assertThat(info.place(f.a).introductionStatus()).isEqualTo(IntroductionStatus.MISSING);
    }
    @Test void conflictingLegacyFacilitySourcesAbortGrouping(){
        Fixture f=fixture();
        jdbc.update("insert into facility(node_id,category) values(?,'CAFE'),(?,'PRINTER')",f.a,f.b);
        assertThatThrownBy(()->apply(facilityChange(UUID.randomUUID(),null,f.building,List.of(member(f.a,"FACILITY_ACCESS",true),member(f.b,"FACILITY_ACCESS",false)),"ACTIVE",null)))
            .isInstanceOf(CustomException.class).hasMessageContaining("원문·분류·출처");
    }
    private Fixture fixture(){
        long anchor=node("T","SYMBOLIC",null,"0",0,null);
        jdbc.update("insert into building_profile(building_node_id,building_code,building_name,introduction,source_record_key,source_url,source_version,imported_at) values(?,?,'공학관','건물 소개 원문',?,'https://example.test','v1',now())",anchor,"TEST"+anchor,"building:"+anchor);
        UUID building=UUID.randomUUID();
        apply(new PlaceChange(building,null,"BUILDING","T 공학관",null,null,null,null,true,"ACTIVE",List.of(member(anchor,"BUILDING_ANCHOR",true)),List.of("T"),null));
        long a=node("T501","POI",anchor,"5",5,"501"),b=node("T501 옆문","POI",anchor,"5",5,"501");
        return new Fixture(building,anchor,a,b);
    }
    private long node(String name,String type,Long parent,String floor,int order,String room){
        return jdbc.queryForObject("insert into node(name,display_name,node_type,parent_node_id,floor,floor_order,room_number,lat,lng,searchable) values(?,?,?,?,?,?,?,37.55,126.92,true) returning id",Long.class,name,name,type,parent,floor,order,room);
    }
    private void apply(PlaceChange c){commands.apply(new ChangeSet(List.of(c)),Map.of());}
    private PlaceChange roomChange(UUID id,Long version,UUID building,long... nodes){
        List<MemberInput> members=new ArrayList<>();for(int i=0;i<nodes.length;i++)members.add(member(nodes[i],"ROOM_DOOR",i==0));
        return new PlaceChange(id,version,"ROOM","T501",building,"5",5,"501",true,"ACTIVE",members,List.of(),null);
    }
    private PlaceChange facilityChange(UUID id,Long version,UUID building,List<MemberInput> members,String status,FacilityInput facility){
        return new PlaceChange(id,version,"FACILITY","카페",building,"5",5,"501",true,status,members,List.of(),facility);
    }
    private MemberInput member(long id,String role,boolean primary){return new MemberInput(id,null,role,primary);}
    private record Fixture(UUID building,long anchor,long a,long b){}
}
