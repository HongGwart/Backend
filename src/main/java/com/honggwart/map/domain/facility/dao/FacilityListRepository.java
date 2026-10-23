package com.honggwart.map.domain.facility.dao;

import com.honggwart.map.domain.facility.dto.response.FacilityListItem;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
public class FacilityListRepository {
    private final NamedParameterJdbcTemplate jdbc;

    public FacilityListRepository(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** Read canonical content in one statement; legacy rows never decide membership or category. */
    public List<FacilityListItem> findAll(String category) {
        String filter = category == null ? "" : " AND f.category = :category";
        return jdbc.query("""
                SELECT p.id, p.legacy_node_id, p.display_name, f.category, f.on_campus,
                       p.building_place_id, bp.building_code,
                       coalesce(bp.building_name, b.display_name) AS building_name,
                       p.floor, p.floor_order, p.room_number, n.lat, n.lng,
                       (SELECT count(*) FROM place_node access
                         WHERE access.place_id = p.id AND access.role = 'FACILITY_ACCESS') AS entrance_count,
                       f.introduction, f.operating_hours_text
                  FROM place p
                  JOIN place_facility_profile f ON f.place_id = p.id
                  JOIN place_node representative ON representative.place_id = p.id
                       AND representative.node_id = p.legacy_node_id
                       AND representative.is_primary AND representative.role = 'FACILITY_ACCESS'
                  JOIN node n ON n.id = representative.node_id
                  LEFT JOIN place b ON b.id = p.building_place_id
                  LEFT JOIN building_profile bp ON bp.place_id = b.id
                 WHERE p.kind = 'FACILITY' AND p.status = 'ACTIVE' AND p.searchable
                """ + filter + " ORDER BY p.display_name, p.id",
                category == null ? Map.of() : Map.of("category", category),
                (rs, rowNum) -> new FacilityListItem(
                        rs.getObject("id", UUID.class), rs.getLong("legacy_node_id"),
                        rs.getString("display_name"), rs.getString("category"), rs.getBoolean("on_campus"),
                        rs.getObject("building_place_id", UUID.class), rs.getString("building_code"),
                        rs.getString("building_name"), rs.getString("floor"), rs.getObject("floor_order", Integer.class),
                        rs.getString("room_number"), rs.getDouble("lat"), rs.getDouble("lng"),
                        rs.getLong("entrance_count"), rs.getString("introduction"), rs.getString("operating_hours_text")));
    }
}
