package com.honggwart.map.domain.photo.dao;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
public class PlacePhotoRepository {
    private final NamedParameterJdbcTemplate jdbc;

    public PlacePhotoRepository(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** A left join distinguishes an existing place without photos from a missing place in one snapshot. */
    public Map<UUID, List<String>> findAll(Collection<UUID> placeIds) {
        if (placeIds.isEmpty()) return Map.of();
        Map<UUID, List<String>> photos = new LinkedHashMap<>();
        jdbc.query("""
                SELECT p.id, photo.object_key
                  FROM place p
                  LEFT JOIN place_photo photo ON photo.place_id = p.id
                 WHERE p.id IN (:placeIds)
                 ORDER BY p.id, photo.display_order
                """, Map.of("placeIds", placeIds), rs -> {
                    UUID placeId = rs.getObject("id", UUID.class);
                    List<String> keys = photos.computeIfAbsent(placeId, ignored -> new ArrayList<>());
                    String key = rs.getString("object_key");
                    if (key != null) keys.add(key);
                });
        return photos;
    }
}
