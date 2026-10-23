package com.honggwart.map.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.nullValue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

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

/** Public catalogue contracts against PostgreSQL, independent of the search rollout flag. */
@AutoConfigureMockMvc
@Transactional
@TestPropertySource(properties = {
        "honggwart.admin.api-key=facility-list-test-key",
        "app.places.enabled=false"
})
class FacilityListApiTest extends IntegrationTest {
    private static final Set<String> NULLABLE_FIELDS = Set.of("buildingPlaceId", "buildingCode", "buildingName",
            "floor", "floorOrder", "roomNumber", "introduction", "operatingHoursText");
    private static final Set<String> ITEM_FIELDS = Set.of("placeId", "legacyNodeId", "displayName", "category",
            "onCampus", "buildingPlaceId", "buildingCode", "buildingName", "floor", "floorOrder", "roomNumber",
            "lat", "lng", "entranceCount", "introduction", "operatingHoursText");

    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired ObjectMapper mapper;

    @Test
    void publicListUsesCanonicalFacilitiesAndCountsEntrancesWithoutDuplicatingLegacyRows() throws Exception {
        Building building = building(true);
        Target cafe = facility(new UUID(0, 1), "A 카페", building, "CAFE", true);
        jdbc.update("""
                UPDATE place_facility_profile SET introduction='현재 편의시설 소개', operating_hours_text='09:00 - 18:00'
                WHERE place_id=?
                """, cafe.id());
        long sideDoor = node("예전 별관 매점", "POI", building.anchor(), "2", 2, "201", 37.56, 126.93);
        jdbc.update("INSERT INTO place_node(node_id,place_id,role,is_primary) VALUES (?,?,'FACILITY_ACCESS',false)",
                sideDoor, cafe.id());
        for (long door : new long[] { cafe.nodeId(), sideDoor }) {
            long legacy = jdbc.queryForObject("""
                    INSERT INTO facility(node_id,place_id,category,on_campus)
                    VALUES (?,?,'OLD_SHOP',false) RETURNING id
                    """, Long.class, door, cafe.id());
            jdbc.update("""
                    INSERT INTO facility_profile(facility_id,introduction,operating_hours_text,
                        source_record_key,source_url,source_version,imported_at)
                    VALUES (?,'예전 시설 소개','예전 운영시간',?,'https://example.test','v1',now())
                    """, legacy, "legacy:" + legacy);
        }
        Target canonicalOnly = facility(new UUID(0, 2), "B 복사실", building, "PRINT_SHOP", true);
        jdbc.update("UPDATE node SET searchable=false WHERE id=?", canonicalOnly.nodeId());
        Target archived = facility(UUID.randomUUID(), "보관 시설", building, "CAFE", true);
        jdbc.update("UPDATE place SET status='ARCHIVED' WHERE id=?", archived.id());
        Target hidden = facility(UUID.randomUUID(), "검색 제외 시설", building, "CAFE", true);
        jdbc.update("UPDATE place SET searchable=false WHERE id=?", hidden.id());
        place(UUID.randomUUID(), "소개 속성 없는 시설", "FACILITY", building);
        place(UUID.randomUUID(), "일반 강의실", "ROOM", building);
        place(UUID.randomUUID(), "일반 지점", "POI", building);
        long unmapped = node("정규 장소 없는 매점", "POI", null, "0", 0, null, 37.55, 126.92);
        jdbc.update("INSERT INTO facility(node_id,category) VALUES (?,'CAFE')", unmapped);
        validFixture();

        mvc.perform(get("/api/admin/layers")).andExpect(status().isUnauthorized());
        String response = mvc.perform(get("/api/facilities"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(2))
                .andExpect(jsonPath("$.items[0].placeId").value(cafe.id().toString()))
                .andExpect(jsonPath("$.items[0].legacyNodeId").value(cafe.nodeId()))
                .andExpect(jsonPath("$.items[0].displayName").value("A 카페"))
                .andExpect(jsonPath("$.items[0].category").value("CAFE"))
                .andExpect(jsonPath("$.items[0].onCampus").value(true))
                .andExpect(jsonPath("$.items[0].buildingPlaceId").value(building.id().toString()))
                .andExpect(jsonPath("$.items[0].buildingCode").value("LIST" + building.anchor()))
                .andExpect(jsonPath("$.items[0].buildingName").value("정식 건물 이름"))
                .andExpect(jsonPath("$.items[0].floor").value("2"))
                .andExpect(jsonPath("$.items[0].floorOrder").value(2))
                .andExpect(jsonPath("$.items[0].roomNumber").value("201"))
                .andExpect(jsonPath("$.items[0].lat").value(37.55))
                .andExpect(jsonPath("$.items[0].lng").value(126.92))
                .andExpect(jsonPath("$.items[0].entranceCount").value(2))
                .andExpect(jsonPath("$.items[0].introduction").value("현재 편의시설 소개"))
                .andExpect(jsonPath("$.items[0].operatingHoursText").value("09:00 - 18:00"))
                .andExpect(jsonPath("$.items[1].placeId").value(canonicalOnly.id().toString()))
                .andExpect(jsonPath("$.items[1].entranceCount").value(1))
                .andReturn().getResponse().getContentAsString();
        JsonNode document = mapper.readTree(response);
        assertThat(keys(document)).containsExactly("items");
        assertThat(keys(document.path("items").get(0))).isEqualTo(ITEM_FIELDS);
        mvc.perform(get("/api/facilities").param("category", "OLD_SHOP"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.items").isEmpty());
    }

    @Test
    void categoryIsTrimmedExactCaseSensitiveAndAcceptsCustomValuesUpToThirtyTwoCharacters() throws Exception {
        Target upper = facility(new UUID(0, 1), "대문자 카페", null, "CAFE", false);
        Target lower = facility(new UUID(0, 2), "소문자 카페", null, "cafe", false);
        String customCategory = "X".repeat(32);
        Target custom = facility(new UUID(0, 3), "새 분류 시설", null, customCategory, false);
        validFixture();

        for (String category : new String[] { "CAFE", " \tCAFE\n ", "\u2003CAFE\u2003" }) {
            mvc.perform(get("/api/facilities").param("category", category))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.items.length()").value(1))
                    .andExpect(jsonPath("$.items[0].placeId").value(upper.id().toString()));
        }
        mvc.perform(get("/api/facilities").param("category", "cafe"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(1))
                .andExpect(jsonPath("$.items[0].placeId").value(lower.id().toString()));
        mvc.perform(get("/api/facilities").param("category", "  " + customCategory + "  "))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(1))
                .andExpect(jsonPath("$.items[0].placeId").value(custom.id().toString()));
        mvc.perform(get("/api/facilities").param("category", "UNKNOWN_CATEGORY"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.items").isEmpty());
    }

    @ParameterizedTest
    @ValueSource(strings = { "", " ", "\t\n", "\u2003", "123456789012345678901234567890123" })
    void rejectsBlankOrTooLongCategories(String category) throws Exception {
        mvc.perform(get("/api/facilities").param("category", category))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("INVALID_PARAMETER"));
    }

    @Test
    void sortsByNameThenUuidAndPreservesMissingContentAndOffCampusBuildingNulls() throws Exception {
        Building building = building(false);
        Target laterUuid = facility(new UUID(0, 20), "B 동일 이름", building, "CAFE", true);
        Target earlierUuid = facility(new UUID(0, 10), "B 동일 이름", building, "CAFE", true);
        Target outside = facility(new UUID(0, 30), "A 교외 시설", null, "RESTAURANT", false);
        validFixture();

        JsonNode document = mapper.readTree(mvc.perform(get("/api/facilities"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(3))
                .andExpect(jsonPath("$.items[0].onCampus").value(false))
                .andExpect(jsonPath("$.items[1].buildingPlaceId").value(building.id().toString()))
                .andExpect(jsonPath("$.items[1].buildingName").value("건물 표시명"))
                .andExpect(jsonPath("$.items[1].buildingCode").value(nullValue()))
                .andReturn().getResponse().getContentAsString());
        List<String> ids = new ArrayList<>();
        document.path("items").forEach(item -> ids.add(item.path("placeId").asText()));
        assertThat(ids).containsExactly(outside.id().toString(), earlierUuid.id().toString(), laterUuid.id().toString());
        JsonNode offCampus = document.path("items").get(0);
        assertThat(keys(offCampus)).isEqualTo(ITEM_FIELDS);
        for (String field : NULLABLE_FIELDS) {
            assertThat(offCampus.get(field).isNull()).as("Explicit null for %s", field).isTrue();
        }
        assertThat(document.path("items").get(1).get("introduction").isNull()).isTrue();
    }

    @Test
    void emptyCatalogueReturnsAnEmptyItemsArray() throws Exception {
        mvc.perform(get("/api/facilities"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.items").isEmpty());
    }

    @Test
    void openApiDocumentsOptionalFreeStringCategoryAndRequiredNullableResponseFields() throws Exception {
        JsonNode spec = mapper.readTree(mvc.perform(get("/v3/api-docs"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        JsonNode operation = spec.path("paths").path("/api/facilities").path("get");
        assertThat(operation.isMissingNode()).isFalse();
        assertThat(operation.has("security")).isFalse();
        assertThat(operation.path("responses").has("400")).isTrue();
        JsonNode category = null;
        for (JsonNode parameter : operation.path("parameters")) {
            if ("category".equals(parameter.path("name").asText())) category = parameter;
        }
        assertThat(category).isNotNull();
        assertThat(category.path("in").asText()).isEqualTo("query");
        assertThat(category.path("required").asBoolean()).isFalse();
        assertThat(category.path("schema").path("type").asText()).isEqualTo("string");
        assertThat(category.path("schema").has("enum")).isFalse();
        JsonNode response = resolve(operation.path("responses").path("200").path("content")
                .path("application/json").path("schema"), spec);
        assertThat(response.path("required").isArray()).isTrue();
        assertThat(response.path("required").get(0).asText()).isEqualTo("items");
        JsonNode item = resolve(response.path("properties").path("items").path("items"), spec);
        assertThat(keys(item.path("properties"))).isEqualTo(ITEM_FIELDS);
        Set<String> required = new HashSet<>();
        item.path("required").forEach(field -> required.add(field.asText()));
        assertThat(required).containsAll(ITEM_FIELDS);
        for (String field : NULLABLE_FIELDS) {
            assertThat(allowsNull(item.path("properties").path(field), spec))
                    .as("OpenAPI must accept null for %s", field).isTrue();
        }
    }

    private Building building(boolean withProfile) {
        long anchor = node("건물 물리 노드", "SYMBOLIC", null, "0", 0, null, 37.55, 126.92);
        UUID id = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO place(id,kind,display_name,legacy_node_id,searchable)
                VALUES (?,'BUILDING','건물 표시명',?,true)
                """, id, anchor);
        jdbc.update("INSERT INTO place_node(node_id,place_id,role,is_primary) VALUES (?,?,'BUILDING_ANCHOR',true)",
                anchor, id);
        if (withProfile) jdbc.update("""
                INSERT INTO building_profile(building_node_id,place_id,building_code,building_name,introduction,
                    source_record_key,source_url,source_version,imported_at)
                VALUES (?,?,?,'정식 건물 이름','건물 소개는 시설에 상속하지 않음',?,'https://example.test','v1',now())
                """, anchor, id, "LIST" + anchor, "building:" + anchor);
        return new Building(id, anchor);
    }

    private Target facility(UUID id, String name, Building building, String category, boolean onCampus) {
        Target target = place(id, name, "FACILITY", building);
        jdbc.update("INSERT INTO place_facility_profile(place_id,category,on_campus) VALUES (?,?,?)",
                id, category, onCampus);
        return target;
    }

    private Target place(UUID id, String name, String kind, Building building) {
        long nodeId = node("오래된 물리 지점 이름", "POI", building == null ? null : building.anchor(),
                building == null ? "0" : "2", building == null ? 0 : 2,
                building == null ? null : "201", 37.55, 126.92);
        jdbc.update("""
                INSERT INTO place(id,kind,display_name,building_place_id,floor,floor_order,room_number,
                    legacy_node_id,searchable)
                VALUES (?,?,?,?,?,?,?,?,true)
                """, id, kind, name, building == null ? null : building.id(), building == null ? null : "2",
                building == null ? null : 2, building == null ? null : "201", nodeId);
        String role = switch (kind) {
            case "ROOM" -> "ROOM_DOOR";
            case "FACILITY" -> "FACILITY_ACCESS";
            default -> "POI_ACCESS";
        };
        jdbc.update("INSERT INTO place_node(node_id,place_id,role,is_primary) VALUES (?,?,?,true)", nodeId, id, role);
        return new Target(id, nodeId);
    }

    private long node(String name, String type, Long parent, String floor, int floorOrder, String room, double lat, double lng) {
        return jdbc.queryForObject("""
                INSERT INTO node(name,display_name,node_type,parent_node_id,floor,floor_order,room_number,lat,lng,searchable)
                VALUES (?,?,?,?,?,?,?,?,?,true) RETURNING id
                """, Long.class, name, name, type, parent, floor, floorOrder, room, lat, lng);
    }

    private void validFixture() { jdbc.execute("SET CONSTRAINTS ALL IMMEDIATE"); }

    private static Set<String> keys(JsonNode value) {
        return value.properties().stream().map(java.util.Map.Entry::getKey).collect(Collectors.toSet());
    }

    private static JsonNode resolve(JsonNode schema, JsonNode spec) {
        return schema.has("$ref") ? spec.at(schema.get("$ref").asText().substring(1)) : schema;
    }

    private static boolean allowsNull(JsonNode schema, JsonNode spec) {
        schema = resolve(schema, spec);
        if (schema.path("nullable").asBoolean()) return true;
        JsonNode type = schema.path("type");
        if (type.isString() && "null".equals(type.asText())) return true;
        if (type.isArray()) for (JsonNode candidate : type) if ("null".equals(candidate.asText())) return true;
        for (String union : new String[] { "anyOf", "oneOf" }) {
            for (JsonNode branch : schema.path(union)) if (allowsNull(branch, spec)) return true;
        }
        return false;
    }

    private record Building(UUID id, long anchor) {}
    private record Target(UUID id, long nodeId) {}
}
