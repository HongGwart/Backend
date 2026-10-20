package com.honggwart.map.domain.search.application;

import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Durable retry queue, deliberately without a place FK so deletions can be retried. */
@Repository
public class SearchIndexFailures {
    public static final UUID FULL_REBUILD = new UUID(0, 0);
    private final JdbcTemplate jdbc;

    public SearchIndexFailures(JdbcTemplate jdbc) { this.jdbc = jdbc; }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void record(UUID placeId, Exception failure) {
        // Exception messages may contain connection information. Store only the failure type.
        jdbc.update("""
                INSERT INTO search_index_failure(place_id, attempts, last_error, updated_at)
                VALUES (?, 1, ?, now())
                ON CONFLICT (place_id) DO UPDATE SET attempts=search_index_failure.attempts+1,
                    last_error=EXCLUDED.last_error, updated_at=now()
                """, placeId, failure.getClass().getSimpleName());
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void clear(UUID placeId) {
        jdbc.update("DELETE FROM search_index_failure WHERE place_id=?", placeId);
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void clearAll() { jdbc.update("DELETE FROM search_index_failure"); }

    @Transactional(readOnly = true, propagation = Propagation.REQUIRES_NEW)
    public List<UUID> pending() {
        return jdbc.query("SELECT place_id FROM search_index_failure ORDER BY updated_at LIMIT 100",
                (row, index) -> row.getObject(1, UUID.class));
    }
}
