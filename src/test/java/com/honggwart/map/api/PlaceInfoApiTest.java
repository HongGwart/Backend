package com.honggwart.map.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.nullValue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.LongStream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

import com.honggwart.map.helper.IntegrationTest;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** HTTP contracts exercised against PostgreSQL, with real Notion building text. */
@AutoConfigureMockMvc
@Transactional
@TestPropertySource(properties = "honggwart.admin.api-key=swagger-test-key")
class PlaceInfoApiTest extends IntegrationTest {
    private static final long MISSING = 8_000_000_000L;
    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired ObjectMapper mapper;

    @Test
    void allThreeReadEndpointsArePublicAndHaveExplicitContentSchemas() throws Exception {
        long building = sourceBuilding("T");
        mvc.perform(get("/api/admin/layers")).andExpect(status().isUnauthorized());

        String buildingJson = mvc.perform(get("/api/buildings/{code}", "T"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.nodeId").value(building))
                .andExpect(jsonPath("$.code").value("T"))
                .andExpect(jsonPath("$.name").value("제4공학관"))
                .andExpect(jsonPath("$.introduction").value(source("T").get("introduction").asText()))
                .andExpect(jsonPath("$.introductionStatus").value("AVAILABLE"))
                .andExpect(jsonPath("$.mainEntranceText").value("정문(3층), 후문(1층)"))
                .andExpect(jsonPath("$.operatingHoursText").value("05:00 - 23:00"))
                .andExpect(jsonPath("$.facilityCounts").value(nullValue()))
                .andReturn().getResponse().getContentAsString();
        assertKeys(buildingJson, Set.of("nodeId", "code", "name", "introduction", "introductionStatus",
                "mainEntranceText", "operatingHoursText", "facilityCounts", "placeId"));

        String placeJson = mvc.perform(get("/api/nodes/{id}/place-info", building))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.kind").value("BUILDING"))
                .andExpect(jsonPath("$.displayName").value("T동"))
                .andExpect(jsonPath("$.building.nodeId").value(building))
                .andExpect(jsonPath("$.building.code").value("T"))
                .andExpect(jsonPath("$.building.name").value("제4공학관"))
                .andExpect(jsonPath("$.floor").value(nullValue()))
                .andExpect(jsonPath("$.floorOrder").value(nullValue()))
                .andExpect(jsonPath("$.roomNumber").value(nullValue()))
                .andExpect(jsonPath("$.facility").value(nullValue()))
                .andExpect(jsonPath("$.introductionSource").value("BUILDING"))
                .andExpect(jsonPath("$.introductionSourceNodeId").value(building))
                .andReturn().getResponse().getContentAsString();
        assertKeys(placeJson, Set.of("nodeId", "kind", "displayName", "building", "floor", "floorOrder",
                "roomNumber", "introduction", "introductionSource", "introductionSourceNodeId",
                "introductionStatus", "facility", "placeId"));

        String batchJson = mvc.perform(get("/api/place-infos").param("nodeIds", Long.toString(building)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].nodeId").value(building))
                .andExpect(jsonPath("$.missingNodeIds").isEmpty())
                .andReturn().getResponse().getContentAsString();
        assertKeys(batchJson, Set.of("items", "missingNodeIds"));
    }

    @Test
    void normalizesBuildingCodesAndDistinguishesMissingContentFromMissingIdentity() throws Exception {
        long building = sourceBuilding("Z1");
        mvc.perform(get("/api/buildings/{code}", " z1동 "))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.nodeId").value(building))
                .andExpect(jsonPath("$.code").value("Z1"))
                .andExpect(jsonPath("$.introduction").value(nullValue()))
                .andExpect(jsonPath("$.introductionStatus").value("MISSING"));
        mvc.perform(get("/api/nodes/{id}/place-info", building))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.introduction").value(nullValue()))
                .andExpect(jsonPath("$.introductionSource").value("BUILDING"))
                .andExpect(jsonPath("$.introductionSourceNodeId").value(building))
                .andExpect(jsonPath("$.introductionStatus").value("MISSING"));
        mvc.perform(get("/api/buildings/UNREGISTERED"))
                .andExpect(status().isNotFound()).andExpect(jsonPath("$.error.code").value("BUILDING_NOT_FOUND"));
        mvc.perform(get("/api/nodes/{id}/place-info", MISSING))
                .andExpect(status().isNotFound()).andExpect(jsonPath("$.error.code").value("NODE_NOT_FOUND"));
    }

    @Test
    void notionTRoomAndRLobbyRoomUseTheirOwnBuildingTextAcrossAnAncestor() throws Exception {
        long t = sourceBuilding("T"), r = sourceBuilding("R");
        long tRoom = node("T701", "POI", t, "7", 7, "701");
        long rFloor = node("R 로비 구역", "SYMBOLIC", r, "L", 1, null);
        long rRoom = node("RL101", "POI", rFloor, "L", 1, "L101");

        mvc.perform(get("/api/place-infos").param("nodeIds", tRoom + "," + rRoom))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].kind").value("ROOM"))
                .andExpect(jsonPath("$.items[0].building.code").value("T"))
                .andExpect(jsonPath("$.items[0].introduction").value(source("T").get("introduction").asText()))
                .andExpect(jsonPath("$.items[0].introductionSourceNodeId").value(t))
                .andExpect(jsonPath("$.items[1].kind").value("ROOM"))
                .andExpect(jsonPath("$.items[1].building.code").value("R"))
                .andExpect(jsonPath("$.items[1].building.name").value("홍문관"))
                .andExpect(jsonPath("$.items[1].introduction").value(source("R").get("introduction").asText()))
                .andExpect(jsonPath("$.items[1].introductionSourceNodeId").value(r))
                .andExpect(jsonPath("$.items[1].floor").value("L"))
                .andExpect(jsonPath("$.items[1].floorOrder").value(1));
    }

    @Test
    void facilityWinsOverRoomNumberAndMissingFacilityTextNeverFallsBackToBuilding() throws Exception {
        long building = sourceBuilding("R");
        long namedFacility = node("R카페", "POI", building, "L", 1, "101");
        long emptyFacility = node("R자료실", "POI", building, "L", 1, "102");
        long noProfileFacility = node("R시설미등록", "POI", building, "L", 1, "103");
        long namedFacilityId = facility(namedFacility, "CAFE", "테스트로 검증한 시설 자체 소개", true);
        facility(emptyFacility, "READING_ROOM", null, true);
        facility(noProfileFacility, "OTHER", null, false);

        mvc.perform(get("/api/nodes/{id}/place-info", namedFacility))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.kind").value("FACILITY"))
                .andExpect(jsonPath("$.introduction").value("테스트로 검증한 시설 자체 소개"))
                .andExpect(jsonPath("$.introductionSource").value("FACILITY"))
                .andExpect(jsonPath("$.introductionSourceNodeId").value(namedFacility))
                .andExpect(jsonPath("$.facility.facilityId").value(namedFacilityId))
                .andExpect(jsonPath("$.facility.category").value("CAFE"))
                .andExpect(jsonPath("$.facility.onCampus").value(true))
                .andExpect(jsonPath("$.facility.operatingHoursText").value(nullValue()));
        for (long id : new long[] { emptyFacility, noProfileFacility }) {
            mvc.perform(get("/api/nodes/{id}/place-info", id))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.kind").value("FACILITY"))
                    .andExpect(jsonPath("$.building.code").value("R"))
                    .andExpect(jsonPath("$.introduction").value(nullValue()))
                    .andExpect(jsonPath("$.introductionStatus").value("MISSING"))
                    .andExpect(jsonPath("$.introductionSource").value("FACILITY"))
                    .andExpect(jsonPath("$.introductionSourceNodeId").value(id));
        }
    }

    @Test
    void unknownAndCyclicAncestryRemainUnresolvedInsteadOfGuessingABuilding() throws Exception {
        long building = sourceBuilding("T");
        long unknown = node("분류하지 않은 지점", "POI", building, "3", 3, null);
        long missingParent = node("소속 없는 호실", "POI", null, "L", 1, "1");
        long cycleA = node("순환 A", "POI", building, "3", 3, "301");
        long cycleB = node("순환 B", "SYMBOLIC", cycleA, "3", 3, null);
        jdbc.update("UPDATE node SET parent_node_id=? WHERE id=?", cycleB, cycleA);

        for (long id : new long[] { unknown, missingParent, cycleA }) {
            mvc.perform(get("/api/nodes/{id}/place-info", id))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.kind").value(id == unknown ? "UNKNOWN" : "ROOM"))
                    .andExpect(jsonPath("$.building").value(nullValue()))
                    .andExpect(jsonPath("$.introduction").value(nullValue()))
                    .andExpect(jsonPath("$.introductionSource").value(nullValue()))
                    .andExpect(jsonPath("$.introductionSourceNodeId").value(nullValue()))
                    .andExpect(jsonPath("$.introductionStatus").value("UNRESOLVED"));
        }
    }

    @Test
    void batchPreservesFirstOccurrenceOrderAndReportsMissingIdsSeparately() throws Exception {
        long t = sourceBuilding("T"), r = sourceBuilding("R");
        mvc.perform(get("/api/place-infos")
                        .param("nodeIds", r + "," + MISSING + "," + t + "," + r + "," + (MISSING + 1) + "," + MISSING))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(2))
                .andExpect(jsonPath("$.items[0].nodeId").value(r))
                .andExpect(jsonPath("$.items[1].nodeId").value(t))
                .andExpect(jsonPath("$.missingNodeIds.length()").value(2))
                .andExpect(jsonPath("$.missingNodeIds[0]").value(MISSING))
                .andExpect(jsonPath("$.missingNodeIds[1]").value(MISSING + 1));
        mvc.perform(get("/api/place-infos").param("nodeIds", MISSING + "," + MISSING))
                .andExpect(status().isOk()).andExpect(jsonPath("$.items").isEmpty())
                .andExpect(jsonPath("$.missingNodeIds.length()").value(1));
    }

    @Test
    void acceptsOneHundredIdsAndRejectsOneHundredAndOneBeforeDeduplicating() throws Exception {
        String hundred = LongStream.range(MISSING, MISSING + 100).mapToObj(Long::toString).collect(Collectors.joining(","));
        mvc.perform(get("/api/place-infos").param("nodeIds", hundred))
                .andExpect(status().isOk()).andExpect(jsonPath("$.items").isEmpty())
                .andExpect(jsonPath("$.missingNodeIds.length()").value(100));
        String duplicateOverflow = LongStream.range(0, 101).mapToObj(ignored -> "1").collect(Collectors.joining(","));
        mvc.perform(get("/api/place-infos").param("nodeIds", duplicateOverflow))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.error.code").value("INVALID_PARAMETER"));
    }

    @ParameterizedTest
    @ValueSource(strings = { "", " ", "0", "-1", "1,", ",1", "1,,2", "1,  ,2", "abc", "1.0", "1e2", "+1", "9223372036854775808" })
    void rejectsInvalidBatchIds(String value) throws Exception {
        mvc.perform(get("/api/place-infos").param("nodeIds", value))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.error.code").value("INVALID_PARAMETER"));
    }

    @Test
    void validatesMissingBatchParameterAndSingleNodeIds() throws Exception {
        mvc.perform(get("/api/place-infos"))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.error.code").value("INVALID_PARAMETER"));
        for (String id : new String[] { "0", "-1", "abc", "9223372036854775808" }) {
            mvc.perform(get("/api/nodes/{id}/place-info", id))
                    .andExpect(status().isBadRequest()).andExpect(jsonPath("$.error.code").value("INVALID_PARAMETER"));
        }
    }

    @ParameterizedTest
    @ValueSource(strings = { "1", "T!", "T-T", "동", "ABCDEFGHIJKLMNOPQRSTUVWXYZ" })
    void rejectsInvalidBuildingCodes(String code) throws Exception {
        mvc.perform(get("/api/buildings/{code}", code))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.error.code").value("INVALID_PARAMETER"));
    }

    @Test
    void openApiMarksExplicitNullFieldsAsRequiredAndModelsNullableReferencesAndEnum() throws Exception {
        JsonNode spec = mapper.readTree(mvc.perform(get("/v3/api-docs")).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString());
        for (String path : new String[] { "/api/buildings/{buildingCode}", "/api/nodes/{nodeId}/place-info", "/api/place-infos" }) {
            JsonNode operation = spec.get("paths").get(path).get("get");
            assertThat(operation.has("security")).as("Public operation: %s", path).isFalse();
            assertThat(operation.get("responses").has("200")).isTrue();
        }
        JsonNode place = spec.get("components").get("schemas").get("PlaceInfoResponse");
        Set<String> required = new HashSet<>();
        place.get("required").forEach(value -> required.add(value.asText()));
        assertThat(required).contains("building", "facility", "introductionSource", "introduction", "floor", "floorOrder");
        for (String field : new String[] { "building", "facility", "introductionSource", "introduction", "floor", "floorOrder" }) {
            assertThat(allowsNull(place.get("properties").get(field), spec, new HashSet<>()))
                    .as("OpenAPI %s must accept the actual null response for %s", spec.get("openapi").asText(), field).isTrue();
        }
    }

    private long sourceBuilding(String code) throws Exception {
        JsonNode source = source(code);
        long nodeId = node(code + "동", "SYMBOLIC", null, "0", 0, null);
        jdbc.update("""
                INSERT INTO building_profile(building_node_id, building_code, building_name, introduction,
                  main_entrance_text, operating_hours_text, source_record_key, source_url, source_version, imported_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, '2026-10-20', current_timestamp)
                """, nodeId, code, source.get("buildingName").asText(), nullableText(source.get("introduction")),
                source.get("mainEntranceText").asText(), source.get("operatingHoursText").asText(), "building:" + code,
                "https://app.notion.com/p/3fe449db63b280ffb724e45ab359476b");
        return nodeId;
    }

    private long node(String name, String type, Long parent, String floor, int order, String room) {
        return jdbc.queryForObject("""
                INSERT INTO node(name, display_name, lat, lng, node_type, parent_node_id, floor, floor_order, searchable, room_number)
                VALUES (?, ?, 37.55, 126.92, ?, ?, ?, ?, true, ?) RETURNING id
                """, Long.class, name, name, type, parent, floor, order, room);
    }

    private long facility(long nodeId, String category, String introduction, boolean withProfile) {
        long id = jdbc.queryForObject("INSERT INTO facility(node_id, category) VALUES (?, ?) RETURNING id", Long.class, nodeId, category);
        if (withProfile) jdbc.update("""
                INSERT INTO facility_profile(facility_id, introduction, source_record_key, source_url, source_version, imported_at)
                VALUES (?, ?, ?, 'https://example.test/verified-facility', 'test-only', current_timestamp)
                """, id, introduction, "test-facility:" + id);
        return id;
    }

    private JsonNode source(String code) throws Exception {
        JsonNode document = mapper.readTree(Files.readString(Path.of("data/place-content/buildings.notion.json")));
        for (JsonNode building : document.get("buildings")) {
            if (code.equals(building.get("buildingCode").asText())) return building;
        }
        throw new AssertionError("Missing reviewed Notion building: " + code);
    }

    private void assertKeys(String json, Set<String> expected) {
        Set<String> actual = mapper.readTree(json).properties().stream().map(java.util.Map.Entry::getKey).collect(Collectors.toSet());
        assertThat(actual).isEqualTo(expected);
    }

    private static boolean allowsNull(JsonNode schema, JsonNode document, Set<String> references) {
        if (schema == null) return false;
        if (schema.isBoolean()) return schema.asBoolean();
        if (schema.has("$ref")) {
            String reference = schema.get("$ref").asText();
            if (!reference.startsWith("#/") || !references.add(reference)) return false;
            return allowsNull(document.at(reference.substring(1)), document, references);
        }
        if (schema.has("enum")) {
            boolean containsNull = false;
            for (JsonNode value : schema.get("enum")) containsNull |= value.isNull();
            if (!containsNull) return false;
        }
        if (schema.has("anyOf") || schema.has("oneOf")) {
            JsonNode branches = schema.has("anyOf") ? schema.get("anyOf") : schema.get("oneOf");
            for (JsonNode branch : branches) if (allowsNull(branch, document, new HashSet<>(references))) return true;
            return false;
        }
        if (schema.has("allOf")) {
            for (JsonNode branch : schema.get("allOf")) if (!allowsNull(branch, document, new HashSet<>(references))) return false;
        }
        JsonNode type = schema.get("type");
        if (type != null) {
            if (type.isArray()) {
                for (JsonNode candidate : type) if ("null".equals(candidate.asText())) return true;
            } else if ("null".equals(type.asText())) return true;
        }
        if (document.get("openapi").asText().startsWith("3.0") && schema.path("nullable").asBoolean()) return true;
        return type == null && !schema.has("enum");
    }

    private static String nullableText(JsonNode value) { return value == null || value.isNull() ? null : value.asText(); }
}
