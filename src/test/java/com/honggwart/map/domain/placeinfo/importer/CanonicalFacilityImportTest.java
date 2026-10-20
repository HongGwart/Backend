package com.honggwart.map.domain.placeinfo.importer;

import static org.assertj.core.api.Assertions.assertThat;

import com.honggwart.map.domain.placeinfo.importer.PlaceContentDocument.FacilityContent;
import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import javax.sql.DataSource;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

/** Standalone importer reads committed fixtures in its own transaction and a disposable database. */
@Testcontainers
class CanonicalFacilityImportTest {
    private static final String SOURCE_URL = "https://www.notion.so/canonical-facility-source";
    private static final String SOURCE_KEY = "cafe:T:1";
    private static final LocalDateTime ORIGINAL_IMPORT = LocalDateTime.of(2026, 1, 2, 3, 4, 5);
    @Container
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:16");
    static DataSource dataSource;
    JdbcTemplate jdbc;
    PlaceContentImportService importer;
    UUID buildingId;
    UUID facilityPlaceId;

    @BeforeAll
    static void migrateDisposableDatabase() {
        dataSource = new DriverManagerDataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
        Flyway.configure().dataSource(dataSource).placeholders(Map.of("remove_seed_data", "true")).load().migrate();
    }

    @BeforeEach
    void commitFixturesBeforeStandaloneImport() {
        jdbc = new JdbcTemplate(dataSource);
        importer = new PlaceContentImportService(dataSource);
        buildingId = UUID.randomUUID();
        facilityPlaceId = UUID.randomUUID();
        jdbc.execute("TRUNCATE TABLE node, place CASCADE");
        new TransactionTemplate(new DataSourceTransactionManager(dataSource)).executeWithoutResult(status -> {
            jdbc.execute("""
                    INSERT INTO node(id,name,display_name,node_type,parent_node_id,floor,floor_order,lat,lng,properties) VALUES
                    (100,'T동','T동','SYMBOLIC',NULL,'0',0,37.0,127.0,'{"buildingCode":"T"}'),
                    (101,'카페 앞문','카페 앞문','POI',100,'1',1,37.01,127.01,'{}'),
                    (102,'카페 뒷문','카페 뒷문','POI',100,'1',1,37.02,127.02,'{}')
                    """);
            jdbc.update("""
                    INSERT INTO place(id,kind,display_name,searchable,status,legacy_node_id)
                    VALUES(?,'BUILDING','공학관',true,'ACTIVE',100)
                    """, buildingId);
            jdbc.update("""
                    INSERT INTO place(id,kind,display_name,building_place_id,floor,floor_order,
                                      searchable,status,legacy_node_id,version)
                    VALUES(?,'FACILITY','카페',?,'1',1,true,'ACTIVE',101,11)
                    """, facilityPlaceId, buildingId);
            jdbc.update("INSERT INTO place_node(node_id,place_id,role,is_primary) VALUES(100,?,'BUILDING_ANCHOR',true)", buildingId);
            jdbc.update("""
                    INSERT INTO place_node(node_id,place_id,role,is_primary)
                    VALUES(101,?,'FACILITY_ACCESS',true),(102,?,'FACILITY_ACCESS',false)
                    """, facilityPlaceId, facilityPlaceId);
            jdbc.update("""
                    INSERT INTO building_profile(building_node_id,building_code,building_name,introduction,
                        source_record_key,source_url,source_version,imported_at,place_id)
                    VALUES(100,'T','공학관','건물 소개','building:T',?,'1',?,?)
                    """, SOURCE_URL, Timestamp.valueOf(ORIGINAL_IMPORT), buildingId);
            jdbc.update("""
                    INSERT INTO facility(id,node_id,category,on_campus,place_id)
                    VALUES(1001,101,'CAFE',true,?),(1002,102,'CAFE',true,?)
                    """, facilityPlaceId, facilityPlaceId);
            // Retired rows intentionally disagree with canonical text and provenance.
            // They must remain byte-for-byte unchanged and never become the current input source.
            jdbc.execute("""
                    INSERT INTO facility_profile(facility_id,introduction,operating_hours_text,source_record_key,
                        source_url,source_version,imported_at,version)
                    VALUES(1001,'퇴역한 앞문 소개','예전 시간','retired:facility','https://example.test/retired','old',
                               timestamp '2025-01-01 00:00:00',41),
                          (1002,'퇴역한 뒷문 소개','예전 시간','retired:facility','https://example.test/retired','old',
                               timestamp '2025-01-01 00:00:00',42)
                    """);
            jdbc.update("""
                    INSERT INTO place_facility_profile(place_id,category,on_campus,introduction,operating_hours_text,
                        source_record_key,source_url,source_version,imported_at,created_at,updated_at,version)
                    VALUES(?,'CAFE',true,'보존할 정식 소개','09:00-18:00',?,?,'1',?,?,?,7)
                    """, facilityPlaceId, SOURCE_KEY, SOURCE_URL, Timestamp.valueOf(ORIGINAL_IMPORT),
                    Timestamp.valueOf(ORIGINAL_IMPORT.minusDays(1)), Timestamp.valueOf(ORIGINAL_IMPORT));
            jdbc.execute("""
                    INSERT INTO edge(from_node_id,to_node_id,weight,edge_type,is_indoor,bidirectional)
                    VALUES(101,102,5,'CORRIDOR',true,true)
                    """);
        });
    }

    @Test
    void twoLegacyFacilityIdsUpdateOneCanonicalProfileAndLeaveRetiredRowsUntouched() {
        Map<String,Object> original = canonical();
        List<Map<String,Object>> retired = retiredRows();
        List<Map<String,Object>> originalNodes = jdbc.queryForList("SELECT * FROM node ORDER BY id");
        List<Map<String,Object>> originalFacilities = jdbc.queryForList("SELECT * FROM facility ORDER BY id");
        List<Map<String,Object>> originalEdges = jdbc.queryForList("SELECT * FROM edge ORDER BY id");
        String updatedUrl = "https://www.notion.so/reviewed-facility-source";
        PlaceContentDocument source = document(updatedUrl, "2", "검수 후 갱신된 소개", null, "10:00-19:00");

        ImportReport preview = importer.importContent(source, bindings(), false);
        assertThat(preview.valid()).as(preview.errors().toString()).isTrue();
        assertThat(preview.applied()).isFalse();
        assertThat(preview.updates()).isEqualTo(1);
        assertThat(canonical()).isEqualTo(original);

        ImportReport applied = importer.importContent(source, bindings(), true);
        assertThat(applied.valid()).as(applied.errors().toString()).isTrue();
        assertThat(applied.applied()).isTrue();
        assertThat(applied.updates()).isEqualTo(1);
        assertThat(applied.inserts()).isZero();
        Map<String,Object> updated = canonical();
        assertThat(updated).containsEntry("introduction", "검수 후 갱신된 소개")
                .containsEntry("operating_hours_text", "10:00-19:00").containsEntry("source_record_key", SOURCE_KEY)
                .containsEntry("source_url", updatedUrl).containsEntry("source_version", "2").containsEntry("version", 8L)
                .containsEntry("created_at", original.get("created_at")).containsEntry("category", "CAFE")
                .containsEntry("on_campus", true);
        assertThat((Timestamp) updated.get("imported_at")).isAfter(Timestamp.valueOf(ORIGINAL_IMPORT));
        assertThat(jdbc.queryForObject("SELECT version FROM place WHERE id=?", Long.class, facilityPlaceId)).isEqualTo(12);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM search_index_failure WHERE place_id=?", Long.class, facilityPlaceId)).isEqualTo(1);
        assertThat(retiredRows()).isEqualTo(retired);
        assertThat(jdbc.queryForList("SELECT * FROM node ORDER BY id")).isEqualTo(originalNodes);
        assertThat(jdbc.queryForList("SELECT * FROM facility ORDER BY id")).isEqualTo(originalFacilities);
        assertThat(jdbc.queryForList("SELECT * FROM edge ORDER BY id")).isEqualTo(originalEdges);

        ImportReport repeated = importer.importContent(source, bindings(), true);
        assertThat(repeated.valid()).as(repeated.errors().toString()).isTrue();
        assertThat(repeated.updates()).isZero();
        assertThat(repeated.inserts()).isZero();
        assertThat(canonical()).isEqualTo(updated);
        assertThat(jdbc.queryForObject("SELECT version FROM place WHERE id=?", Long.class, facilityPlaceId)).isEqualTo(12);
        assertThat(retiredRows()).isEqualTo(retired);
    }

    @Test
    void omittedTextUsesCanonicalSourceAndExplicitClearNeverFallsBackToRetiredProfiles() {
        Map<String,Object> original = canonical();
        List<Map<String,Object>> retired = retiredRows();
        ImportReport preserved = importer.importContent(document(SOURCE_URL, "1", null, null, null), bindings(), true);
        assertThat(preserved.valid()).as(preserved.errors().toString()).isTrue();
        assertThat(preserved.updates()).isZero();
        assertThat(preserved.inserts()).isZero();
        assertThat(canonical()).isEqualTo(original);
        assertThat(retiredRows()).isEqualTo(retired);

        ImportReport cleared = importer.importContent(document(SOURCE_URL, "2", null, true, null), bindings(), true);
        assertThat(cleared.valid()).as(cleared.errors().toString()).isTrue();
        assertThat(cleared.updates()).isEqualTo(1);
        Map<String,Object> afterClear = canonical();
        assertThat(afterClear).containsEntry("introduction", null).containsEntry("operating_hours_text", "09:00-18:00")
                .containsEntry("source_record_key", SOURCE_KEY).containsEntry("source_url", SOURCE_URL)
                .containsEntry("source_version", "2").containsEntry("version", 8L)
                .containsEntry("created_at", original.get("created_at"));
        assertThat(retiredRows()).isEqualTo(retired);

        ImportReport missingAgain = importer.importContent(document(SOURCE_URL, "2", null, null, null), bindings(), true);
        assertThat(missingAgain.valid()).as(missingAgain.errors().toString()).isTrue();
        assertThat(missingAgain.updates()).isZero();
        assertThat(canonical()).isEqualTo(afterClear);
        assertThat(retiredRows()).isEqualTo(retired);
    }

    private Map<String,Object> canonical() {
        return jdbc.queryForMap("SELECT * FROM place_facility_profile WHERE place_id=?", facilityPlaceId);
    }
    private List<Map<String,Object>> retiredRows() {
        return jdbc.queryForList("SELECT * FROM facility_profile ORDER BY facility_id");
    }
    private static PlaceContentDocument document(String url, String version, String introduction, Boolean clear, String hours) {
        return new PlaceContentDocument(url, version, List.of(), List.of(new FacilityContent(
                SOURCE_KEY, "T", "1", List.of(101L, 102L), "CAFE", introduction, clear, hours)));
    }
    private static BuildingBindings bindings() { return new BuildingBindings(Map.of("T", 100L)); }
}
