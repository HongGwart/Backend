package com.honggwart.map.domain.place.application;

import com.honggwart.map.domain.node.domain.*;
import com.honggwart.map.domain.place.domain.*;
import com.honggwart.map.domain.place.domain.event.PlaceChangedEvent;
import com.honggwart.map.domain.routing.domain.event.GraphChangedEvent;
import com.honggwart.map.global.exception.*;
import java.util.*;
import java.util.stream.Collectors;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.namedparam.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** All callers flush physical-node writes before calling these commands. */
@Service
@Transactional
public class PlaceCommands {
    public record MemberInput(Long nodeId, UUID editorId, String role, boolean primary) {}
    public record FacilityInput(String category, boolean onCampus, String introduction,
                                String operatingHoursText, String sourceRecordKey, String sourceUrl, String sourceVersion) {}
    /** For ROOM, floor/floorOrder describe the primary door; other doors may be on other floors. */
    public record PlaceChange(UUID id, Long expectedVersion, String kind, String displayName,
                              UUID buildingPlaceId, String floor, Integer floorOrder, String roomNumber,
                              boolean searchable, String status, List<MemberInput> members,
                              List<String> aliases, FacilityInput facility) {}
    public record ChangeSet(List<PlaceChange> places) {}
    private final NamedParameterJdbcTemplate jdbc;
    private final PlaceCatalog catalog;
    private final ApplicationEventPublisher events;
    private final boolean enabled;
    public PlaceCommands(NamedParameterJdbcTemplate jdbc, PlaceCatalog catalog, ApplicationEventPublisher events,
                         @Value("${app.places.enabled:false}") boolean enabled) {
        this.jdbc=jdbc; this.catalog=catalog; this.events=events; this.enabled=enabled;
    }

    public List<PlaceView> apply(ChangeSet changes, Map<UUID,Long> editorNodeIds) {
        if (changes == null) return List.of();
        if (changes.places()==null || changes.places().isEmpty() || changes.places().size()>1000) invalid("places는 1~1000개여야 합니다.");
        Set<UUID> ids = new LinkedHashSet<>();
        Set<Long> nodeIds = new HashSet<>();
        Map<UUID,PlaceView> previous = new HashMap<>();
        for (PlaceChange c : changes.places()) {
            if (c==null || c.id()==null || !ids.add(c.id())) invalid("장소 UUID가 없거나 중복되었습니다.");
            validate(c);
            for (MemberInput m:c.members()) if(!nodeIds.add(memberId(m,editorNodeIds))) invalid("한 문은 한 장소에만 속합니다.");
        }
        for(UUID id:ids)catalog.find(id).ifPresent(p->p.members().forEach(m->nodeIds.add(m.nodeId())));
        if (!nodeIds.isEmpty()) jdbc.queryForList("select id from node where id in (:ids) order by id for update",Map.of("ids",nodeIds),Long.class);
        jdbc.queryForList("select id from place where id in (:ids) order by id for update",Map.of("ids",ids),UUID.class);
        for (PlaceChange c: changes.places()) {
            PlaceView old=catalog.find(c.id()).orElse(null);
            if (old==null && c.expectedVersion()!=null) conflict("생성할 장소에는 expectedVersion을 지정하지 않습니다.");
            if (old!=null && !Objects.equals(c.expectedVersion(),old.version())) conflict("장소 버전이 변경되었습니다: "+c.id());
            if (old!=null && !old.kind().equals(c.kind())) conflict("장소 종류 변경은 별도 검수된 재분류가 필요합니다.");
            if(old!=null && old.kind().equals("BUILDING")) {
                Long anchor=c.members().stream().filter(m->"BUILDING_ANCHOR".equals(m.role())).map(m->memberId(m,editorNodeIds)).findFirst().orElse(null);
                if(!Objects.equals(old.legacyNodeId(),anchor))conflict("기존 건물 앵커는 교체할 수 없습니다. 건물 프로필 매핑을 별도로 검수하세요.");
            }
            if (old!=null) previous.put(c.id(),old);
            for(MemberInput m:c.members()) {
                long nodeId=memberId(m,editorNodeIds);
                if(jdbc.queryForObject("select count(*) from node where id=:id",Map.of("id",nodeId),Long.class)!=1) throw new CustomException(ErrorCode.NODE_NOT_FOUND);
                catalog.forNode(nodeId).ifPresent(owner->{if(!ids.contains(owner.id()))conflict("다른 장소의 문을 변경 목록 없이 가져올 수 없습니다: "+nodeId);});
            }
        }
        // Clear only places explicitly named in this change set. Foreign representatives are deferred.
        jdbc.update("delete from place_node where place_id in (:ids)",Map.of("ids",ids));
        for(PlaceChange c:changes.places()) {
            Long representative=c.members().stream().filter(m->"BUILDING".equals(c.kind())?"BUILDING_ANCHOR".equals(m.role()):m.primary()).map(m->memberId(m,editorNodeIds)).findFirst().orElse(null);
            MapSqlParameterSource a=params(c).addValue("representative",representative);
            if(previous.containsKey(c.id())) {
                jdbc.update("""
                    update place set display_name=:name,building_place_id=:building,floor=:floor,floor_order=:floorOrder,
                       room_number=:room,searchable=:searchable,status=:status,legacy_node_id=:representative,
                       version=version+1,updated_at=now() where id=:id
                    """,a);
            } else jdbc.update("""
                insert into place(id,kind,display_name,building_place_id,floor,floor_order,room_number,searchable,status,legacy_node_id)
                values(:id,:kind,:name,:building,:floor,:floorOrder,:room,:searchable,:status,:representative)
                """,a);
            for(MemberInput m:c.members()) jdbc.update("insert into place_node(node_id,place_id,role,is_primary) values(:node,:place,:role,:primary)",
                Map.of("node",memberId(m,editorNodeIds),"place",c.id(),"role",m.role(),"primary",m.primary()));
            jdbc.update("delete from place_alias where place_id=:id",Map.of("id",c.id()));
            for(String alias:new LinkedHashSet<>(c.aliases()==null?List.of():c.aliases())) {
                if(alias==null||alias.isBlank()||alias.length()>200) invalid("별칭은 1~200자여야 합니다.");
                jdbc.update("insert into place_alias values(:id,:alias)",Map.of("id",c.id(),"alias",alias.strip()));
            }
            if("BUILDING".equals(c.kind()) && representative!=null)
                jdbc.update("update building_profile set place_id=:id where building_node_id=:node",Map.of("id",c.id(),"node",representative));
            if(c.facility()!=null) saveFacilityContent(c.id(),c.facility());
            jdbc.update("""
                insert into place_change_audit(place_id,previous_legacy_node_id,operation) values(:id,:old,:op)
                """,new MapSqlParameterSource("id",c.id()).addValue("old",previous.containsKey(c.id())?previous.get(c.id()).legacyNodeId():null)
                .addValue("op",previous.containsKey(c.id())?c.status():"CREATE"));
        }
        // Legacy facility IDs stay attached to their original physical nodes, now pointing at the canonical place.
        jdbc.update("""
            update facility f set place_id=pn.place_id from place_node pn join place p on p.id=pn.place_id
             where f.node_id=pn.node_id and pn.place_id in (:ids) and p.kind='FACILITY'
            """,Map.of("ids",ids));
        copyLegacyFacilityContent(ids);
        validateMemberships();
        publish(ids);
        return catalog.findAll(ids);
    }

    private void validate(PlaceChange c) {
        if(c.kind()==null || !Set.of("BUILDING","ROOM","FACILITY","POI").contains(c.kind())
            || c.status()==null || !Set.of("ACTIVE","ARCHIVED").contains(c.status())
            || c.displayName()==null||c.displayName().isBlank()||c.displayName().length()>200||c.members()==null) invalid("장소 종류·상태·이름·출입구를 확인하세요.");
        if(c.members().stream().anyMatch(Objects::isNull)) invalid("빈 출입구는 허용하지 않습니다.");
        long primary=c.members().stream().filter(MemberInput::primary).count();
        if(primary>1 || ("ACTIVE".equals(c.status())&&primary!=1)) invalid("활성 장소에는 대표 노드가 정확히 하나 필요합니다.");
        if("ROOM".equals(c.kind())&&(c.buildingPlaceId()==null||blank(c.floor())||c.floorOrder()==null||blank(c.roomNumber()))) invalid("호실에는 건물·대표 출입구 층·호실번호가 필요합니다.");
        for(MemberInput m:c.members()) {
            Set<String> roles=switch(c.kind()){case "BUILDING"->Set.of("BUILDING_ANCHOR","BUILDING_ENTRANCE");case "ROOM"->Set.of("ROOM_DOOR");case "FACILITY"->Set.of("FACILITY_ACCESS");default->Set.of("POI_ACCESS");};
            if(m.role()==null||!roles.contains(m.role()))invalid("장소 종류에 맞지 않는 출입구 역할입니다.");
        }
        if("BUILDING".equals(c.kind()) && (c.buildingPlaceId()!=null || c.members().stream().filter(m->"BUILDING_ANCHOR".equals(m.role())).count()!=1))invalid("건물의 대표는 상징 앵커여야 합니다.");
        if((c.floor()!=null&&c.floor().length()>20)||(c.roomNumber()!=null&&c.roomNumber().length()>20))invalid("층·호실번호는 20자 이하여야 합니다.");
        if(c.facility()!=null&&!"FACILITY".equals(c.kind()))invalid("시설 콘텐츠는 FACILITY에만 저장할 수 있습니다.");
    }
    private MapSqlParameterSource params(PlaceChange c) {
        return new MapSqlParameterSource("id",c.id()).addValue("kind",c.kind()).addValue("name",c.displayName().strip())
            .addValue("building",c.buildingPlaceId()).addValue("floor",c.floor()).addValue("floorOrder",c.floorOrder())
            .addValue("room",c.roomNumber()==null?null:c.roomNumber().strip()).addValue("searchable",c.searchable()).addValue("status",c.status());
    }
    private long memberId(MemberInput m,Map<UUID,Long> editors) {
        if((m.nodeId()==null)==(m.editorId()==null)) {invalid("출입구는 nodeId 또는 editorId 하나만 지정합니다.");}
        Long id=m.nodeId()!=null?m.nodeId():editors.get(m.editorId());
        if(id==null||id<=0) {invalid("해석할 수 없는 출입구 ID입니다.");}
        return id;
    }
    public Set<Long> changedNodeIds(ChangeSet changes,Map<UUID,Long> editors) {
        Set<Long> ids=new HashSet<>(); if(changes==null)return ids;
        validateStructure(changes);
        for(PlaceChange c:changes.places()) {
            catalog.find(c.id()).ifPresent(p->p.members().forEach(m->ids.add(m.nodeId())));
            if(c.members()!=null) for(MemberInput m:c.members()) {
                if(m.nodeId()!=null)ids.add(m.nodeId()); else if(editors.containsKey(m.editorId()))ids.add(editors.get(m.editorId()));
            }
        }return ids;
    }
    public void validateStructure(ChangeSet changes) {
        if(changes==null||changes.places()==null||changes.places().isEmpty()||changes.places().size()>1000)invalid("장소 변경 목록이 필요합니다.");
        Set<UUID> ids=new HashSet<>();
        for(PlaceChange c:changes.places()) {
            if(c==null||c.id()==null||!ids.add(c.id()))invalid("장소 UUID가 없거나 중복되었습니다.");
            validate(c);
            for(MemberInput m:c.members()) {
                if((m.nodeId()==null)==(m.editorId()==null)||(m.nodeId()!=null&&m.nodeId()<=0))invalid("출입구는 유효한 nodeId 또는 editorId 하나를 지정합니다.");
            }
        }
    }
    public void lockNodes(ChangeSet changes,Map<UUID,Long> editors) {
        Set<Long> ids=changedNodeIds(changes,editors);
        if(!ids.isEmpty())jdbc.queryForList("select id from node where id in (:ids) order by id for update",Map.of("ids",ids),Long.class);
    }
    public Set<Long> affectedLayerIds(ChangeSet changes) {
        Set<Long> ids=changedNodeIds(changes,Map.of()); if(ids.isEmpty())return Set.of();
        return new TreeSet<>(jdbc.queryForList("select distinct layer_id from node where id in (:ids) and layer_id is not null",Map.of("ids",ids),Long.class));
    }
    public void validateNodeChange(Node node,String name,NodeType type,Node parent,String floor,int floorOrder,String roomNumber,boolean searchable) {
        if(node.getId()==null)return;
        catalog.forNode(node.getId()).ifPresent(p->{
            Map<String,Object> old=jdbc.queryForMap("select name,node_type,parent_node_id,floor,floor_order,room_number,searchable from node where id=:id",Map.of("id",node.getId()));
            if(!Objects.equals(old.get("name"),name)||!Objects.equals(old.get("node_type"),type.name())
                ||!Objects.equals(old.get("parent_node_id"),parent==null?null:parent.getId())||!Objects.equals(old.get("floor"),floor)
                ||!Objects.equals(old.get("floor_order"),floorOrder)||!Objects.equals(old.get("room_number"),roomNumber)
                ||!Objects.equals(old.get("searchable"),searchable))conflict("장소에 연결된 노드의 이름·소속·분류 변경은 장소 API 또는 편집 v3를 사용하세요.");
        });
    }
    public void beforeDelete(Collection<Long> nodeIds) {
        Set<UUID> affected=new HashSet<>();
        for(long id:nodeIds) catalog.forNode(id).ifPresent(p->{
            if(Objects.equals(p.legacyNodeId(),id)||p.members().stream().anyMatch(m->m.nodeId()==id&&"BUILDING_ANCHOR".equals(m.role())))
                conflict("대표/건물 앵커를 삭제하기 전에 장소를 명시적으로 변경하세요.");
            affected.add(p.id());
        });
        if(!affected.isEmpty())jdbc.update("update place set version=version+1,updated_at=now() where id in (:ids)",Map.of("ids",affected));
        publish(affected);
    }
    public void nodesSaved(Collection<Long> ids) {
        Set<UUID> changed=new HashSet<>();
        for(long id:ids) {
            Optional<PlaceView> existing=catalog.forNode(id);
            if(existing.isPresent()){changed.add(existing.get().id());continue;}
            if(!enabled)continue;
            Map<String,Object> n=jdbc.queryForMap("select * from node where id=:id",Map.of("id",id));
            if(!"POI".equals(n.get("node_type")))continue;
            boolean hasFacility=jdbc.queryForObject("select count(*) from facility where node_id=:id",Map.of("id",id),Long.class)>0;
            if(!hasFacility&&!Boolean.TRUE.equals(n.get("searchable"))&&blank((String)n.get("room_number")))continue;
            UUID building=n.get("parent_node_id")==null?null:catalog.forNode(((Number)n.get("parent_node_id")).longValue()).filter(p->p.kind().equals("BUILDING")).map(PlaceView::id).orElse(null);
            String kind=hasFacility?"FACILITY":building!=null&&!blank((String)n.get("room_number"))?"ROOM":"POI";
            String role=kind.equals("ROOM")?"ROOM_DOOR":kind.equals("FACILITY")?"FACILITY_ACCESS":"POI_ACCESS";
            UUID placeId=UUID.randomUUID();
            String name=(String)n.get("display_name");if(blank(name))name=(String)n.get("name");if(blank(name))name="POI "+id;
            apply(new ChangeSet(List.of(new PlaceChange(placeId,null,kind,name,building,(String)n.get("floor"),(Integer)n.get("floor_order"),
                (String)n.get("room_number"),(Boolean)n.get("searchable"),"ACTIVE",List.of(new MemberInput(id,null,role,true)),List.of(),null))),Map.of());
            changed.add(placeId);
        }
        publish(changed);
    }
    public void copyPlaces(Map<Long,Long> nodeMapping) {
        Map<UUID,PlaceView> groups=new LinkedHashMap<>();
        nodeMapping.keySet().forEach(id->catalog.forNode(id).ifPresent(p->groups.put(p.id(),p)));
        for(PlaceView old:groups.values()) {
            if(old.kind().equals("BUILDING"))continue;
            List<Long> copied=old.members().stream().map(PlaceMember::nodeId).filter(nodeMapping::containsKey).map(nodeMapping::get).toList();
            if(copied.isEmpty())continue;
            Map<String,Object> n=jdbc.queryForMap("select * from node where id=:id",Map.of("id",copied.getFirst()));
            UUID building=n.get("parent_node_id")==null?null:catalog.forNode(((Number)n.get("parent_node_id")).longValue()).filter(p->p.kind().equals("BUILDING")).map(PlaceView::id).orElse(null);
            if(old.kind().equals("ROOM")&&building==null)conflict("호실을 복사하려면 대상 건물의 장소 매핑이 먼저 필요합니다.");
            String kind=old.kind();
            String role=kind.equals("ROOM")?"ROOM_DOOR":kind.equals("FACILITY")?"FACILITY_ACCESS":"POI_ACCESS";
            List<MemberInput> members=copied.stream().map(id->new MemberInput(id,null,role,id.equals(copied.getFirst()))).toList();
            apply(new ChangeSet(List.of(new PlaceChange(UUID.randomUUID(),null,kind,Objects.toString(n.get("display_name"),old.displayName()),building,
                (String)n.get("floor"),(Integer)n.get("floor_order"),(String)n.get("room_number"),old.searchable(),"ACTIVE",members,old.aliases(),null))),Map.of());
        }
    }
    public void validateFacilityChange(Long facilityId,long nodeId,String category,boolean onCampus,Map<String,Object> properties) {
        catalog.forNode(nodeId).ifPresent(p->{
            if(p.kind().equals("BUILDING")||p.members().size()>1)conflict("다중 문 시설 또는 건물 분류는 장소 API에서 변경하세요.");

        });
        if(facilityId!=null)jdbc.query("select node_id from facility where id=:id",Map.of("id",facilityId),rs->{
            long old=rs.getLong(1);if(old!=nodeId&&catalog.forNode(old).isPresent())conflict("등록된 시설 장소의 문을 구형 API로 재지정할 수 없습니다.");
        });
    }
    public void facilitySaved(long facilityId) {
        Long nodeId=jdbc.queryForObject("select node_id from facility where id=:id",Map.of("id",facilityId),Long.class);
        nodesSaved(List.of(nodeId));
        catalog.forNode(nodeId).ifPresent(p->{
            if(!p.kind().equals("FACILITY")) {
                jdbc.update("update place set kind='FACILITY',version=version+1,updated_at=now() where id=:id",Map.of("id",p.id()));
                jdbc.update("update place_node set role='FACILITY_ACCESS' where place_id=:id",Map.of("id",p.id()));
            }
            jdbc.update("update facility set place_id=:place where id=:id",Map.of("place",p.id(),"id",facilityId));
            copyLegacyFacilityContent(Set.of(p.id()));
            jdbc.update("update place_facility_profile p set category=f.category,on_campus=f.on_campus,updated_at=now(),version=p.version+1 from facility f where f.id=:id and p.place_id=f.place_id",Map.of("id",facilityId));
            jdbc.update("update place set version=version+1,updated_at=now() where id=:id",Map.of("id",p.id()));
            publish(Set.of(p.id()));
        });
    }
    public void beforeFacilityDelete(long facilityId) {
        jdbc.query("select node_id from facility where id=:id",Map.of("id",facilityId),rs->{
            catalog.forNode(rs.getLong(1)).ifPresent(p->{conflict("장소에 연결된 시설은 장소 보관 API를 사용하세요. 소개는 문 삭제와 독립적으로 보존합니다.");});
        });
    }
    private void saveFacilityContent(UUID id,FacilityInput f) {
        if(blank(f.category())||f.category().length()>32)invalid("시설 카테고리가 필요합니다.");
        if((f.introduction()!=null&&(f.introduction().length()>500||f.introduction().contains("\n")||f.introduction().contains("\r")))
            ||(f.operatingHoursText()!=null&&f.operatingHoursText().length()>100)
            ||(f.sourceRecordKey()!=null&&f.sourceRecordKey().length()>200)||(f.sourceVersion()!=null&&f.sourceVersion().length()>100))invalid("시설 소개·출처 필드 길이나 한 줄 형식이 올바르지 않습니다.");
        MapSqlParameterSource a=new MapSqlParameterSource("id",id).addValue("category",f.category()).addValue("campus",f.onCampus())
            .addValue("intro",blank(f.introduction())?null:f.introduction()).addValue("hours",f.operatingHoursText())
            .addValue("key",f.sourceRecordKey()).addValue("url",f.sourceUrl()).addValue("sourceVersion",f.sourceVersion());
        jdbc.update("""
            insert into place_facility_profile(place_id,category,on_campus,introduction,operating_hours_text,source_record_key,source_url,source_version)
            values(:id,:category,:campus,:intro,:hours,:key,:url,:sourceVersion)
            on conflict(place_id) do update set category=excluded.category,on_campus=excluded.on_campus,introduction=excluded.introduction,
               operating_hours_text=excluded.operating_hours_text,source_record_key=excluded.source_record_key,source_url=excluded.source_url,
               source_version=excluded.source_version,version=place_facility_profile.version+1,updated_at=now()
            """,a);
    }
    private void copyLegacyFacilityContent(Set<UUID> ids) {
        if(ids.isEmpty())return;
        Long conflicts=jdbc.queryForObject("""
            select count(*) from (select f.place_id from facility f left join facility_profile p on p.facility_id=f.id
              where f.place_id in (:ids) group by f.place_id
              having count(distinct row(f.category,f.on_campus,p.introduction,p.operating_hours_text,p.source_record_key,p.source_url,p.source_version))>1) x
            """,Map.of("ids",ids),Long.class);
        if(conflicts>0)conflict("시설 원문·분류·출처가 다른 문들을 자동 병합할 수 없습니다.");
        jdbc.update("""
            insert into place_facility_profile(place_id,category,on_campus,introduction,operating_hours_text,source_record_key,
              source_url,source_version,imported_at,created_at,updated_at,version)
            select distinct on(f.place_id) f.place_id,f.category,f.on_campus,p.introduction,p.operating_hours_text,p.source_record_key,
              p.source_url,p.source_version,p.imported_at,coalesce(p.created_at,f.created_at),coalesce(p.updated_at,f.updated_at),coalesce(p.version,0)
              from facility f left join facility_profile p on p.facility_id=f.id where f.place_id in (:ids)
              order by f.place_id,f.id on conflict(place_id) do nothing
            """,Map.of("ids",ids));
    }
    private void validateMemberships() {
        try {
            jdbc.getJdbcTemplate().execute("SET CONSTRAINTS ALL IMMEDIATE");
            jdbc.getJdbcTemplate().execute("SET CONSTRAINTS ALL DEFERRED");
        } catch(org.springframework.dao.DataIntegrityViolationException ex) {
            throw new CustomException(ErrorCode.PLACE_CONFLICT,"노드 역할·건물·층·호실·대표 또는 프로필 관계가 일치하지 않습니다. 호실의 대표 층은 대표 출입구와 같아야 합니다.");
        }
    }
    private void publish(Collection<UUID> ids) {
        if(ids.isEmpty())return;
        Set<UUID> expanded=new HashSet<>(ids);
        expanded.addAll(jdbc.queryForList("select id from place where building_place_id in (:ids)",Map.of("ids",ids),UUID.class));
        events.publishEvent(new PlaceChangedEvent(expanded)); events.publishEvent(new GraphChangedEvent());
    }
    private static boolean blank(String s){return s==null||s.isBlank();}
    private static void invalid(String message){throw new CustomException(ErrorCode.INVALID_PARAMETER,message);}
    private static void conflict(String message){throw new CustomException(ErrorCode.PLACE_CONFLICT,message);}
}
