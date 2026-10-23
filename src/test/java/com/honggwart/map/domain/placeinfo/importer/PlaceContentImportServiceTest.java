package com.honggwart.map.domain.placeinfo.importer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.nio.file.Path;

import javax.sql.DataSource;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

import com.honggwart.map.domain.placeinfo.importer.PlaceContentDocument.BuildingContent;
import com.honggwart.map.domain.placeinfo.importer.PlaceContentDocument.FacilityContent;

/** Only a disposable PostgreSQL database is used; no app context or ES is started. */
@Testcontainers
class PlaceContentImportServiceTest {
    @Container
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:16");
    static DataSource dataSource;
    JdbcTemplate jdbc;
    PlaceContentImportService importer;

    @BeforeAll
    static void migrateDisposableDatabase() {
        dataSource = new DriverManagerDataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
        Flyway.configure().dataSource(dataSource).placeholders(Map.of("remove_seed_data", "true")).load().migrate();
    }

    @BeforeEach
    void fixtures() {
        jdbc = new JdbcTemplate(dataSource);
        jdbc.execute("TRUNCATE TABLE node CASCADE");
        jdbc.execute("""
                INSERT INTO node(id, name, node_type, floor, floor_order, lat, lng, properties, parent_node_id) VALUES
                (100, 'T동', 'SYMBOLIC', '0', 0, 37.0, 127.0, '{"buildingCode":"T"}', NULL),
                (200, 'C동', 'SYMBOLIC', '0', 0, 37.1, 127.1, '{"buildingCode":"C"}', NULL),
                (101, '카페 앞문', 'POI', '1', 1, 37.01, 127.01, '{}', 100),
                (102, '카페 뒷문', 'ENTRANCE', '1', 1, 37.02, 127.02, '{}', 100),
                (103, NULL, 'WAYPOINT', '1', 1, 37.03, 127.03, '{}', 100),
                (201, 'C동 카페', 'POI', '1', 1, 37.11, 127.11, '{}', 200)
                """);
        jdbc.execute("INSERT INTO node_alias(node_id,alias) VALUES (100,'공학관'), (200,'인문사회관')");
        jdbc.execute("INSERT INTO facility(id,node_id,category,on_campus) VALUES (1001,101,'CAFE',true), (1002,102,'CAFE',true), (2001,201,'CAFE',true)");
        jdbc.execute("INSERT INTO edge(from_node_id,to_node_id,weight,edge_type,is_indoor,bidirectional) VALUES (101,103,5,'CORRIDOR',true,true)");
        importer = new PlaceContentImportService(dataSource);
    }

    @Test
    void dryRunApplyAndRepeatLeaveGraphUntouchedAndAreIdempotent() {
        List<Map<String, Object>> originalNodes = jdbc.queryForList("SELECT * FROM node ORDER BY id");
        List<Map<String, Object>> originalFacilities = jdbc.queryForList("SELECT * FROM facility ORDER BY id");
        List<Map<String, Object>> originalEdges = jdbc.queryForList("SELECT * FROM edge ORDER BY id");
        PlaceContentDocument source = document(building("건물 소개", null), facility("시설 소개", null, List.of(101L, 102L)));

        ImportReport preview = importer.importContent(source, bindings(), false);
        assertThat(preview.valid()).isTrue();
        assertThat(preview.applied()).isFalse();
        assertThat(preview.inserts()).isEqualTo(3);
        assertThat(count("building_profile")).isZero();
        assertThat(count("facility_profile")).isZero();

        ImportReport applied = importer.importContent(source, bindings(), true);
        assertThat(applied.valid()).isTrue();
        assertThat(applied.applied()).isTrue();
        assertThat(count("building_profile")).isEqualTo(1);
        assertThat(count("facility_profile")).isEqualTo(2);
        List<Map<String, Object>> firstRows = jdbc.queryForList("SELECT * FROM building_profile");
        List<Map<String, Object>> firstFacilityRows = jdbc.queryForList("SELECT * FROM facility_profile ORDER BY facility_id");

        ImportReport repeated = importer.importContent(source, bindings(), true);
        assertThat(repeated.unchanged()).isEqualTo(3);
        assertThat(repeated.inserts()).isZero();
        assertThat(repeated.updates()).isZero();
        assertThat(jdbc.queryForList("SELECT * FROM building_profile")).isEqualTo(firstRows);
        assertThat(jdbc.queryForList("SELECT * FROM facility_profile ORDER BY facility_id")).isEqualTo(firstFacilityRows);
        assertThat(jdbc.queryForList("SELECT * FROM node ORDER BY id")).isEqualTo(originalNodes);
        assertThat(jdbc.queryForList("SELECT * FROM facility ORDER BY id")).isEqualTo(originalFacilities);
        assertThat(jdbc.queryForList("SELECT * FROM edge ORDER BY id")).isEqualTo(originalEdges);
    }

    @Test
    void nullPreservesTextAndOnlyExplicitClearDeletesIntroduction() {
        importer.importContent(document(building("건물 소개", null), facility("시설 소개", null, List.of(101L, 102L))), bindings(), true);
        BuildingContent missingBuilding = new BuildingContent(null, "T", "공학관", null, null, null, null, null);
        FacilityContent missingFacility = new FacilityContent("cafe:T:1", "T", "1", List.of(101L, 102L), "CAFE", null, null, null);
        ImportReport preserved = importer.importContent(document(missingBuilding, missingFacility), bindings(), true);
        assertThat(preserved.unchanged()).isEqualTo(3);
        assertThat(jdbc.queryForObject("SELECT introduction FROM building_profile", String.class)).isEqualTo("건물 소개");
        assertThat(jdbc.queryForList("SELECT introduction FROM facility_profile", String.class)).containsOnly("시설 소개");

        ImportReport cleared = importer.importContent(document(building(null, true), facility(null, true, List.of(101L, 102L))), bindings(), true);
        assertThat(cleared.updates()).isEqualTo(3);
        assertThat(jdbc.queryForObject("SELECT introduction FROM building_profile", String.class)).isNull();
        assertThat(jdbc.queryForList("SELECT introduction FROM facility_profile", String.class)).containsOnlyNulls();
        assertThat(jdbc.queryForObject("SELECT version FROM building_profile", Long.class)).isEqualTo(1);
        assertThat(jdbc.queryForList("SELECT version FROM facility_profile", Long.class)).containsOnly(1L);
    }

    @Test
    void oneInvalidFacilityPreventsAllBuildingAndFacilityWrites() {
        FacilityContent wrongCategory = new FacilityContent("cafe:T:1", "T", "1", List.of(101L), "RESTAURANT", "설명", null, null);
        ImportReport report = importer.importContent(document(building("건물 소개", null), wrongCategory), bindings(), true);
        assertError(report, "FACILITY_CATEGORY_MISMATCH");
        assertThat(count("building_profile")).isZero();
        assertThat(count("facility_profile")).isZero();
    }

    @Test
    void databaseFailureRollsBackEarlierWrites() {
        jdbc.execute("CREATE FUNCTION reject_content_import() RETURNS trigger LANGUAGE plpgsql AS $$ BEGIN RAISE EXCEPTION 'test rollback'; END $$");
        jdbc.execute("CREATE TRIGGER reject_content_import BEFORE INSERT ON facility_profile FOR EACH ROW EXECUTE FUNCTION reject_content_import()");
        try {
            assertThatThrownBy(() -> importer.importContent(document(building("소개", null), facility("시설", null, List.of(101L))), bindings(), true))
                    .isInstanceOf(DataAccessException.class);
            assertThat(count("building_profile")).isZero();
            assertThat(count("facility_profile")).isZero();
        } finally {
            jdbc.execute("DROP TRIGGER reject_content_import ON facility_profile");
            jdbc.execute("DROP FUNCTION reject_content_import()");
        }
    }

    @Test
    void ambiguousAliasAndUnresolvedOrNonSymbolicBindingAreRejected() {
        jdbc.execute("INSERT INTO node_alias(node_id,alias) VALUES (200,' t 동 ')");
        assertError(importer.importContent(document(building("소개", null)), bindings(), false), "AMBIGUOUS_BUILDING");
        jdbc.execute("DELETE FROM node_alias WHERE node_id=200 AND alias=' t 동 '");
        assertError(importer.importContent(document(building("소개", null)), new BuildingBindings(Map.of("T", 101L)), false), "INVALID_BUILDING_NODE");
        Map<String, Long> unresolved = new LinkedHashMap<>();
        unresolved.put("T", null);
        assertError(importer.importContent(document(building("소개", null)), new BuildingBindings(unresolved), false), "UNRESOLVED_BUILDING");
    }

    @Test
    void sharedOfficialNameDoesNotOverrideUnambiguousBuildingCodes() {
        BuildingContent t = new BuildingContent(null, "T", "공유 건물명", "T 소개", null, null, null, false);
        BuildingContent c = new BuildingContent(null, "C", "공유 건물명", "C 소개", null, null, null, false);
        jdbc.execute("INSERT INTO node_alias(node_id,alias) VALUES (100,'공유 건물명'),(200,'공유 건물명')");
        PlaceContentDocument source = new PlaceContentDocument("https://www.notion.so/source", "1", List.of(t, c), List.of());
        ImportReport report = importer.importContent(source, new BuildingBindings(Map.of("T", 100L, "C", 200L)), true);
        assertThat(report.valid()).isTrue();
        assertThat(report.inserts()).isEqualTo(2);
        assertThat(jdbc.queryForList("SELECT introduction FROM building_profile ORDER BY building_code", String.class)).containsExactly("C 소개", "T 소개");
    }

    @Test
    void facilitiesOnlyImportUsesReviewedProfileCodeButRejectsConflictingGraphCode() {
        jdbc.execute("UPDATE node SET name='공학관', properties='{}' WHERE id=100");
        jdbc.execute("DELETE FROM node_alias WHERE node_id=100");
        assertThat(importer.importContent(document(building("건물 소개", null)), bindings(), true).valid()).isTrue();
        PlaceContentDocument facilityOnly = new PlaceContentDocument("https://www.notion.so/source", "1", List.of(),
                List.of(facility("시설 소개", null, List.of(101L))));
        ImportReport report = importer.importContent(facilityOnly, bindings(), true);
        assertThat(report.valid()).as(report.errors().toString()).isTrue();
        assertThat(report.inserts()).isEqualTo(1);
        jdbc.execute("UPDATE node SET name='C동' WHERE id=100");
        assertError(importer.importContent(facilityOnly, bindings(), true), "BUILDING_CODE_CONFLICT");
        jdbc.execute("UPDATE node SET name='공학관', properties='{\"buildingCode\":\"C\"}' WHERE id=100");
        assertError(importer.importContent(facilityOnly, bindings(), true), "BUILDING_CODE_CONFLICT");
    }

    @Test
    void rejectsCodesThatCannotBeAddressedByThePublicApi() {
        BuildingContent invalid = new BuildingContent(null, "A-B", "공학관", "소개", null, null, null, false);
        assertError(importer.importContent(document(invalid), new BuildingBindings(Map.of("A-B", 100L)), true), "INVALID_BUILDING_CODE");
        assertThat(count("building_profile")).isZero();
    }

    @Test
    void completeAncestryRejectsCyclesAboveTargetAndNestedRegisteredBuildings() {
        jdbc.execute("UPDATE node SET parent_node_id=101 WHERE id=100");
        assertError(importer.importContent(document(building("소개", null)), bindings(), true), "INVALID_BUILDING_ANCESTRY");
        jdbc.execute("UPDATE node SET parent_node_id=NULL WHERE id=100");
        BuildingContent c = new BuildingContent(null, "C", "인문사회관", "C 소개", null, null, null, false);
        assertThat(importer.importContent(document(c), new BuildingBindings(Map.of("C", 200L)), true).valid()).isTrue();
        jdbc.execute("UPDATE node SET parent_node_id=100 WHERE id=200");
        jdbc.execute("UPDATE node SET parent_node_id=200 WHERE id=101");
        assertError(importer.importContent(document(building("소개", null), facility("시설", null, List.of(101L))), bindings(), true), "FACILITY_LOCATION_MISMATCH");
        jdbc.execute("UPDATE node SET parent_node_id=NULL WHERE id=200");
        jdbc.execute("UPDATE node SET parent_node_id=200 WHERE id=100");
        assertError(importer.importContent(document(building("소개", null)), bindings(), true), "INVALID_BUILDING_ANCESTRY");
    }

    @Test
    void reviewedNotionSourceImportsAll23BuildingsWith19IntroductionsAndFourNulls() throws Exception {
        PlaceContentDocument source = PlaceContentImportCli.read(Path.of("data/place-content/buildings.notion.json"), PlaceContentDocument.class);
        assertThat(source.buildings()).hasSize(23);
        jdbc.execute("TRUNCATE TABLE node CASCADE");
        Map<String, Long> ids = new LinkedHashMap<>();
        long id = 1000;
        for (BuildingContent content : source.buildings()) {
            id++;
            ids.put(content.buildingCode(), id);
            jdbc.update("INSERT INTO node(id,name,node_type,floor,floor_order,lat,lng,properties) VALUES (?,?,'SYMBOLIC','0',0,37,127,CAST(? AS jsonb))",
                    id, content.buildingCode() + "동", "{\"buildingCode\":\"" + content.buildingCode() + "\"}");
            // A/B/C/D intentionally share the same official-name alias.
            jdbc.update("INSERT INTO node_alias(node_id,alias) VALUES (?,?)", id, content.buildingName());
        }
        List<Map<String, Object>> originalNodes = jdbc.queryForList("SELECT * FROM node ORDER BY id");
        List<Map<String, Object>> originalAliases = jdbc.queryForList("SELECT * FROM node_alias ORDER BY id");
        BuildingBindings reviewedBindings = new BuildingBindings(ids);
        ImportReport preview = importer.importContent(source, reviewedBindings, false);
        assertThat(preview.valid()).as(preview.errors().toString()).isTrue();
        assertThat(preview.inserts()).isEqualTo(23);
        assertThat(count("building_profile")).isZero();
        ImportReport applied = importer.importContent(source, reviewedBindings, true);
        assertThat(applied.valid()).as(applied.errors().toString()).isTrue();
        assertThat(count("building_profile")).isEqualTo(23);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM building_profile WHERE introduction IS NOT NULL", Long.class)).isEqualTo(19);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM building_profile WHERE introduction IS NULL", Long.class)).isEqualTo(4);
        assertThat(importer.importContent(source, reviewedBindings, true).unchanged()).isEqualTo(23);
        assertThat(jdbc.queryForList("SELECT * FROM node ORDER BY id")).isEqualTo(originalNodes);
        assertThat(jdbc.queryForList("SELECT * FROM node_alias ORDER BY id")).isEqualTo(originalAliases);
    }

    @Test
    void buildingProfileIdentityCannotBeReassignedOrCombinedWithFacility() {
        importer.importContent(document(building("소개", null)), bindings(), true);
        BuildingContent changedSource = new BuildingContent("other-source", "T", "공학관", "소개2", null, null, null, false);
        assertError(importer.importContent(document(changedSource), bindings(), true), "SOURCE_RECORD_CONFLICT");
        jdbc.execute("INSERT INTO facility(node_id,category,on_campus) VALUES (100,'CAFE',true)");
        assertError(importer.importContent(document(building("소개", null)), bindings(), false), "BUILDING_FACILITY_CONFLICT");
    }

    @Test
    void facilityMustBeRegisteredAndMatchExactFloorParentAndCampus() {
        jdbc.execute("DELETE FROM facility WHERE id=1001");
        assertError(importer.importContent(document(building("소개", null), facility("시설", null, List.of(101L))), bindings(), false), "FACILITY_NOT_REGISTERED");
        assertError(importer.importContent(document(building("소개", null), facility("시설", null, List.of(201L))), bindings(), false), "FACILITY_LOCATION_MISMATCH");
        jdbc.execute("UPDATE node SET floor='2' WHERE id=102");
        assertError(importer.importContent(document(building("소개", null), facility("시설", null, List.of(102L))), bindings(), false), "FACILITY_LOCATION_MISMATCH");
        jdbc.execute("UPDATE node SET floor='1' WHERE id=102");
        jdbc.execute("UPDATE facility SET on_campus=false WHERE id=1002");
        assertError(importer.importContent(document(building("소개", null), facility("시설", null, List.of(102L))), bindings(), false), "FACILITY_CATEGORY_MISMATCH");
    }

    @Test
    void cyclicParentChainIsRejectedWithoutHanging() {
        jdbc.execute("UPDATE node SET parent_node_id=102 WHERE id=101");
        jdbc.execute("UPDATE node SET parent_node_id=101 WHERE id=102");
        assertError(importer.importContent(document(building("소개", null), facility("시설", null, List.of(101L))), bindings(), false), "FACILITY_LOCATION_MISMATCH");
    }

    @Test
    void sourceGroupMustRetainCompleteTargetSetAndConsistentText() {
        importer.importContent(document(building("소개", null), facility("시설", null, List.of(101L, 102L))), bindings(), true);
        assertError(importer.importContent(document(building("소개", null), facility("새 소개", null, List.of(101L))), bindings(), true), "SOURCE_TARGET_SET_CHANGED");
        jdbc.execute("UPDATE facility_profile SET introduction='다른 소개' WHERE facility_id=1002");
        assertError(importer.importContent(document(building("소개", null), facility(null, null, List.of(101L, 102L))), bindings(), true), "INCONSISTENT_SOURCE_GROUP");
        ImportReport repaired = importer.importContent(document(building("소개", null), facility("검수된 소개", null, List.of(101L, 102L))), bindings(), true);
        assertThat(repaired.valid()).isTrue();
        assertThat(jdbc.queryForList("SELECT introduction FROM facility_profile", String.class)).containsOnly("검수된 소개");
    }

    @Test
    void missingIntroductionStaysNullAndDoesNotBecomeEmptyString() {
        ImportReport report = importer.importContent(document(building(null, null)), bindings(), true);
        assertThat(report.valid()).isTrue();
        assertThat(report.warnings()).extracting(ImportReport.Issue::code).contains("INTRODUCTION_MISSING");
        assertThat(jdbc.queryForObject("SELECT introduction FROM building_profile", String.class)).isNull();
        assertThat(jdbc.queryForObject("SELECT facility_inventory_complete FROM building_profile", Boolean.class)).isFalse();
        assertError(importer.importContent(document(building("  ", null)), bindings(), true), "INVALID_FIELD");
        assertError(importer.importContent(document(building("소개", true)), bindings(), true), "CONFLICTING_INTRODUCTION");
    }

    @Test
    void schemaVersionIsVerifiedWithoutRunningMigrations() {
        jdbc.execute("UPDATE flyway_schema_history SET success=false WHERE version='8'");
        try {
            assertError(importer.importContent(document(building("소개", null)), bindings(), true), "SCHEMA_NOT_READY");
            assertThat(count("building_profile")).isZero();
            assertThat(jdbc.queryForObject("SELECT success FROM flyway_schema_history WHERE version='8'", Boolean.class)).isFalse();
        } finally {
            jdbc.execute("UPDATE flyway_schema_history SET success=true WHERE version='8'");
        }
    }

    private static PlaceContentDocument document(BuildingContent building, FacilityContent... facilities) {
        return new PlaceContentDocument("https://www.notion.so/source", "2026-10-20", List.of(building), List.of(facilities));
    }

    private static BuildingContent building(String introduction, Boolean clear) {
        return new BuildingContent(null, "T", "공학관", introduction, clear, "정문", "09:00~18:00", false);
    }

    private static FacilityContent facility(String introduction, Boolean clear, List<Long> targets) {
        return new FacilityContent("cafe:T:1", "T", "1", targets, "CAFE", introduction, clear, "10:00~17:00");
    }

    private static BuildingBindings bindings() { return new BuildingBindings(Map.of("T", 100L)); }
    private long count(String table) { return jdbc.queryForObject("SELECT count(*) FROM " + table, Long.class); }
    private static void assertError(ImportReport report, String code) {
        assertThat(report.valid()).isFalse();
        assertThat(report.applied()).isFalse();
        assertThat(report.errors()).extracting(ImportReport.Issue::code).contains(code);
    }
}
