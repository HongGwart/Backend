package com.honggwart.map.domain.placeinfo.dao;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.*;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

/** Bounded bulk ancestry reads avoid one lazy-loading query per card/ancestor. */
@Repository
public class PlaceInfoReadRepository {
    private final NamedParameterJdbcTemplate jdbc;

    public PlaceInfoReadRepository(NamedParameterJdbcTemplate jdbc) { this.jdbc = jdbc; }

    public Optional<Long> buildingId(String code) {
        return jdbc.query("select building_node_id from building_profile where building_code=:code",
                Map.of("code", code), (rs, row) -> rs.getLong(1)).stream().findFirst();
    }

    public Map<Long, List<Ancestor>> ancestry(Collection<Long> ids) {
        if (ids.isEmpty()) return Map.of();
        List<Ancestor> rows = jdbc.query("""
                with recursive ancestry as (
                  select id as requested_id, id, parent_node_id, array[id] as visited,
                         false as cycle, 0 as depth
                    from node where id in (:ids)
                  union all
                  select a.requested_id, n.id, n.parent_node_id, a.visited || n.id,
                         n.id=any(a.visited), a.depth+1
                    from ancestry a join node n on n.id=a.parent_node_id
                   where not a.cycle and a.depth < 100
                )
                select a.requested_id, a.depth, a.cycle, n.id, n.parent_node_id, n.node_type,
                       n.display_name, n.floor, n.floor_order, n.room_number,
                       b.building_node_id, b.building_code, b.building_name,
                       b.introduction as building_introduction, b.main_entrance_text,
                       b.operating_hours_text as building_hours, b.facility_inventory_complete,
                       f.id as facility_id,
                       case when f.place_id is not null then cp.category else f.category end as category,
                       case when f.place_id is not null then cp.on_campus else f.on_campus end as on_campus,
                       case when f.place_id is not null then cp.introduction else p.introduction end as facility_introduction,
                       case when f.place_id is not null then cp.operating_hours_text else p.operating_hours_text end as facility_hours
                  from ancestry a join node n on n.id=a.id
                  left join building_profile b on b.building_node_id=n.id
                  left join facility f on f.node_id=n.id
                  left join facility_profile p on p.facility_id=f.id
                  left join place_facility_profile cp on cp.place_id=f.place_id
                 order by a.requested_id, a.depth
                """, Map.of("ids", ids), this::ancestor);
        Map<Long, List<Ancestor>> result = new LinkedHashMap<>();
        rows.forEach(row -> result.computeIfAbsent(row.requestedId(), ignored -> new ArrayList<>()).add(row));
        return result;
    }

    /** Includes unprofiled facilities and broken ancestry so callers cannot publish partial counts. */
    public List<InventoryRow> inventory(Collection<Long> buildingIds) {
        if (buildingIds.isEmpty()) return List.of();
        return jdbc.query("""
                with recursive descendants as (
                  select id as building_id, id, array[id] as visited, false as cycle, 0 as depth
                    from node where id in (:ids)
                  union all
                  select d.building_id, n.id, d.visited || n.id, n.id=any(d.visited), d.depth+1
                    from descendants d join node n on n.parent_node_id=d.id
                   where not d.cycle and d.depth < 100
                )
                select d.building_id, d.id, d.cycle, d.depth,
                       b.building_node_id as nested_building_id,
                       f.id as facility_id, f.category, p.source_record_key,
                       exists(select 1 from node child where child.parent_node_id=d.id) as has_children
                  from descendants d
                  left join building_profile b on b.building_node_id=d.id
                  left join facility f on f.node_id=d.id and f.on_campus=true
                  left join facility_profile p on p.facility_id=f.id
                 order by d.building_id, d.id
                """, Map.of("ids", buildingIds), (rs, index) -> new InventoryRow(
                        rs.getLong("building_id"), rs.getLong("id"), rs.getBoolean("cycle"),
                        rs.getInt("depth"), rs.getObject("nested_building_id", Long.class),
                        rs.getObject("facility_id", Long.class), rs.getString("category"),
                        rs.getString("source_record_key"), rs.getBoolean("has_children")));
    }

    public Map<UUID,BuildingData> canonicalBuildings(Collection<UUID> ids) {
        if(ids.isEmpty())return Map.of();
        Map<UUID,BuildingData> result=new HashMap<>();
        jdbc.query("select * from building_profile where place_id in (:ids)",Map.of("ids",ids),rs->{
            result.put(rs.getObject("place_id",UUID.class),new BuildingData(rs.getLong("building_node_id"),rs.getString("building_code"),
                rs.getString("building_name"),rs.getString("introduction"),rs.getString("main_entrance_text"),
                rs.getString("operating_hours_text"),rs.getBoolean("facility_inventory_complete")));});
        return result;
    }

    private Ancestor ancestor(ResultSet rs, int index) throws SQLException {
        BuildingData building = rs.getObject("building_node_id") == null ? null : new BuildingData(
                rs.getLong("building_node_id"), rs.getString("building_code"), rs.getString("building_name"),
                rs.getString("building_introduction"), rs.getString("main_entrance_text"),
                rs.getString("building_hours"), rs.getBoolean("facility_inventory_complete"));
        FacilityData facility = rs.getObject("facility_id") == null ? null : new FacilityData(
                rs.getLong("facility_id"), rs.getString("category"), rs.getBoolean("on_campus"),
                rs.getString("facility_introduction"), rs.getString("facility_hours"));
        return new Ancestor(rs.getLong("requested_id"), rs.getInt("depth"), rs.getBoolean("cycle"),
                rs.getLong("id"), rs.getObject("parent_node_id", Long.class), rs.getString("node_type"),
                rs.getString("display_name"), rs.getString("floor"), rs.getInt("floor_order"),
                rs.getString("room_number"), building, facility);
    }

    public record BuildingData(long nodeId, String code, String name, String introduction,
                               String mainEntranceText, String operatingHoursText, boolean inventoryComplete) {}
    public record FacilityData(long id, String category, boolean onCampus, String introduction, String operatingHoursText) {}
    public record Ancestor(long requestedId, int depth, boolean cycle, long id, Long parentId,
                           String nodeType, String displayName, String floor, int floorOrder, String roomNumber,
                           BuildingData building, FacilityData facility) {}
    public record InventoryRow(long buildingId, long nodeId, boolean cycle, int depth, Long nestedBuildingId,
                               Long facilityId, String category, String sourceRecordKey, boolean hasChildren) {}
}
