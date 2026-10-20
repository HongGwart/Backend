package com.honggwart.map.domain.placeinfo;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Map;
import java.util.UUID;

import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.FlywayException;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

/** Exercises the V7 to V8 upgrade in disposable PostgreSQL schemas. */
@Testcontainers
class PlaceProfileMigrationTest {
    @Container
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:16");

    @Test
    void rejectsExistingDuplicateFacilitiesWithoutDeletingOrMergingData() {
        String schema = schema();
        flyway(schema, "7").migrate();
        JdbcTemplate jdbc = jdbc(schema);
        long nodeId = insertNode(jdbc);
        jdbc.update("INSERT INTO facility(node_id, category) VALUES (?, 'CAFE'), (?, 'PRINTER')", nodeId, nodeId);

        assertThatThrownBy(() -> flyway(schema, "8").migrate())
                .isInstanceOf(FlywayException.class)
                .hasStackTraceContaining("multiple facility rows reference node_id(s): " + nodeId)
                .hasStackTraceContaining("does not merge or delete them");

        assertThat(jdbc.queryForObject("SELECT count(*) FROM facility WHERE node_id = ?", Long.class, nodeId))
                .isEqualTo(2L);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM node WHERE id = ?", Long.class, nodeId)).isEqualTo(1L);
        assertThat(jdbc.queryForObject("SELECT to_regclass('" + schema + ".building_profile')::text", String.class)).isNull();
    }

    @Test
    void upgradesExistingGraphWithoutSeedingContentOrChangingItsIdentity() {
        String schema = schema();
        flyway(schema, "7").migrate();
        JdbcTemplate jdbc = jdbc(schema);
        long nodeId = insertNode(jdbc);
        long facilityId = jdbc.queryForObject(
                "INSERT INTO facility(node_id, category, properties) VALUES (?, 'CAFE', '{\"unchanged\":true}') RETURNING id",
                Long.class, nodeId);

        assertThat(flyway(schema, "8").migrate().migrationsExecuted).isEqualTo(1);

        assertThat(jdbc.queryForObject("SELECT count(*) FROM building_profile", Long.class)).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM facility_profile", Long.class)).isZero();
        assertThat(jdbc.queryForMap("SELECT id, node_id, category, properties::text FROM facility WHERE id = ?", facilityId))
                .containsEntry("id", facilityId).containsEntry("node_id", nodeId).containsEntry("category", "CAFE")
                .containsEntry("properties", "{\"unchanged\": true}");
        assertThat(jdbc.queryForMap("SELECT name, floor, floor_order FROM node WHERE id = ?", nodeId))
                .containsEntry("name", "existing graph node").containsEntry("floor", "L").containsEntry("floor_order", 1);
        assertThat(flyway(schema, "8").migrate().migrationsExecuted).isZero();
    }

    private static String schema() {
        return "profile_" + UUID.randomUUID().toString().replace("-", "");
    }

    private static Flyway flyway(String schema, String target) {
        return Flyway.configure().dataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword())
                .schemas(schema).defaultSchema(schema).locations("classpath:db/migration")
                .placeholders(Map.of("remove_seed_data", "true")).target(target).load();
    }

    private static JdbcTemplate jdbc(String schema) {
        String url = POSTGRES.getJdbcUrl();
        return new JdbcTemplate(new DriverManagerDataSource(url + (url.contains("?") ? "&" : "?") + "currentSchema=" + schema,
                POSTGRES.getUsername(), POSTGRES.getPassword()));
    }

    private static long insertNode(JdbcTemplate jdbc) {
        return jdbc.queryForObject("""
                INSERT INTO node(name, lat, lng, floor, floor_order, node_type, searchable)
                VALUES ('existing graph node', 37.55, 126.92, 'L', 1, 'POI', true) RETURNING id
                """, Long.class);
    }
}
