package com.honggwart.map.domain.place.application;

import com.honggwart.map.domain.place.domain.*;
import java.util.*;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

/** A bounded set of queries; no lazy associations or node-by-node ancestry reads. */
@Repository
@Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
public class PlaceCatalog {
    private final NamedParameterJdbcTemplate jdbc;
    public PlaceCatalog(NamedParameterJdbcTemplate jdbc) { this.jdbc = jdbc; }

    public List<PlaceView> all() { return load(null); }
    public Optional<PlaceView> find(UUID id) { return load(List.of(id)).stream().findFirst(); }
    public List<PlaceView> findAll(Collection<UUID> ids) { return ids.isEmpty() ? List.of() : load(ids); }
    public Optional<PlaceView> forNode(long nodeId) {
        return jdbc.query("select place_id from place_node where node_id=:id", Map.of("id", nodeId),
                (rs, i) -> rs.getObject(1, UUID.class)).stream().findFirst().flatMap(this::find);
    }
    public Map<Long,PlaceView> forNodes(Collection<Long> nodeIds) {
        if(nodeIds.isEmpty())return Map.of();
        Map<Long,UUID> mapping=new LinkedHashMap<>();
        jdbc.query("select node_id,place_id from place_node where node_id in (:ids)",Map.of("ids",nodeIds),
            rs->{mapping.put(rs.getLong(1),rs.getObject(2,UUID.class));});
        Map<UUID,PlaceView> places=new HashMap<>();findAll(new HashSet<>(mapping.values())).forEach(p->places.put(p.id(),p));
        Map<Long,PlaceView> result=new LinkedHashMap<>();mapping.forEach((node,id)->result.put(node,places.get(id)));return result;
    }
    public record SearchEligibility(List<UUID> placeIds, List<Long> unmappedNodeIds) {}

    /** Read both identities in one DB snapshot; an unreviewed node remains a node. */
    public SearchEligibility searchEligibility() {
        List<UUID> placeIds = jdbc.query("""
                select id from place where searchable and status='ACTIVE' order by id
                """, Map.of(), (rs, i) -> rs.getObject("id", UUID.class));
        List<Long> nodeIds = jdbc.queryForList("""
                select n.id from node n
                 where n.searchable and not exists (select 1 from place_node pn where pn.node_id=n.id)
                 order by n.id
                """, Map.of(), Long.class);
        return new SearchEligibility(placeIds, nodeIds);
    }
    public Map<UUID,FacilityContent> facilities(Collection<UUID> ids) {
        if(ids.isEmpty())return Map.of();
        Map<UUID,FacilityContent> result=new HashMap<>();
        jdbc.query("""
            select f.*, (select x.id from facility x join place p on p.id=x.place_id where x.place_id=f.place_id
              order by (x.node_id=p.legacy_node_id) desc,x.id limit 1) as legacy_id
            from place_facility_profile f where f.place_id in (:ids)
            """,Map.of("ids",ids),rs->{UUID id=rs.getObject("place_id",UUID.class);
                result.put(id,new FacilityContent(id,rs.getString("category"),rs.getBoolean("on_campus"),rs.getString("introduction"),
                    rs.getString("operating_hours_text"),rs.getObject("legacy_id",Long.class)));});
        return result;
    }
    public Optional<FacilityContent> facility(UUID id) {
        return jdbc.query("""
            select f.*, (select x.id from facility x join place p on p.id=x.place_id
                          where x.place_id=f.place_id
                          order by (x.node_id=p.legacy_node_id) desc, x.id limit 1) as legacy_id
              from place_facility_profile f where f.place_id=:id
            """, Map.of("id",id), (rs,i) -> new FacilityContent(id, rs.getString("category"),
                rs.getBoolean("on_campus"), rs.getString("introduction"), rs.getString("operating_hours_text"),
                rs.getObject("legacy_id",Long.class))).stream().findFirst();
    }
    private List<PlaceView> load(Collection<UUID> ids) {
        String filter = ids == null ? "" : " where p.id in (:ids)";
        Map<String,?> args = ids == null ? Map.of() : Map.of("ids",ids);
        Map<UUID,List<PlaceMember>> members = new HashMap<>();
        jdbc.query("""
            select p.id, pn.node_id, pn.role, pn.is_primary, n.name, n.lat, n.lng,
                   n.floor, n.floor_order, n.node_type, n.layer_id
              from place p join place_node pn on pn.place_id=p.id join node n on n.id=pn.node_id
            """ + filter + " order by pn.node_id", args, rs -> {
                UUID id=rs.getObject("id",UUID.class);
                members.computeIfAbsent(id,k->new ArrayList<>()).add(new PlaceMember(rs.getLong("node_id"),
                    rs.getString("role"), rs.getBoolean("is_primary"),rs.getString("name"),
                    rs.getDouble("lat"),rs.getDouble("lng"),rs.getString("floor"),rs.getInt("floor_order"),
                    rs.getString("node_type"),rs.getObject("layer_id",Long.class)));
            });
        Map<UUID,List<String>> aliases = new HashMap<>();
        jdbc.query("select p.id,a.alias from place p join place_alias a on a.place_id=p.id" + filter + " order by a.alias",
            args, rs -> { aliases.computeIfAbsent(rs.getObject("id",UUID.class), k->new ArrayList<>()).add(rs.getString("alias")); });
        return jdbc.query("select p.* from place p"+filter+" order by p.id", args, (rs,i) -> {
            UUID id=rs.getObject("id",UUID.class);
            return new PlaceView(id,rs.getString("kind"),rs.getString("display_name"),
                rs.getObject("building_place_id",UUID.class),rs.getString("floor"),rs.getObject("floor_order",Integer.class),
                rs.getString("room_number"),rs.getBoolean("searchable"),rs.getString("status"),
                rs.getObject("legacy_node_id",Long.class),rs.getLong("version"),
                members.getOrDefault(id,List.of()),aliases.getOrDefault(id,List.of()));
        });
    }
}
