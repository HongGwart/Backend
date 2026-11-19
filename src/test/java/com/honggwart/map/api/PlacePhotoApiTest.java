package com.honggwart.map.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.honggwart.map.domain.place.application.PlaceCommands;
import com.honggwart.map.domain.place.application.PlaceCommands.ChangeSet;
import com.honggwart.map.domain.place.application.PlaceCommands.FacilityInput;
import com.honggwart.map.domain.place.application.PlaceCommands.MemberInput;
import com.honggwart.map.domain.place.application.PlaceCommands.PlaceChange;
import com.honggwart.map.global.exception.CustomException;
import com.honggwart.map.global.exception.ErrorCode;
import com.honggwart.map.helper.IntegrationTest;
import com.honggwart.map.infra.storage.client.R2StorageClient;
import java.net.URI;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** Real PostgreSQL mappings and offline SDK signatures, without an R2 account or network requests. */
@AutoConfigureMockMvc
@Transactional
@TestPropertySource(properties = "honggwart.admin.api-key=photo-test-key")
class PlacePhotoApiTest extends IntegrationTest {
    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired ObjectMapper mapper;
    @Autowired PlaceCommands commands;
    @MockitoSpyBean R2StorageClient storage;

    @Test
    void publicSingleQueryReturnsAllPhotosInDisplayOrderWithUsableExpiringUrls() throws Exception {
        Target building = building();
        photo(building.id(), 20, "buildings/R/third.jpg");
        photo(building.id(), 0, "buildings/R/한글 첫 사진 +%?#.jpg");
        photo(building.id(), 10, "buildings/R/second.jpg");
        Instant before = Instant.now();

        mvc.perform(get("/api/admin/layers")).andExpect(status().isUnauthorized());
        JsonNode response = single(building.id());

        assertThat(fields(response)).containsExactlyInAnyOrder("placeId", "photos");
        assertThat(response.path("placeId").asText()).isEqualTo(building.id().toString());
        assertThat(photoPaths(response)).containsExactly(
                "buildings/R/한글 첫 사진 +%?#.jpg", "buildings/R/second.jpg", "buildings/R/third.jpg");
        for (JsonNode photo : response.path("photos")) {
            assertThat(fields(photo)).containsExactlyInAnyOrder("url", "expiresAt");
            URI url = URI.create(photo.path("url").asText());
            assertThat(url.getScheme()).isEqualTo("https");
            assertThat(url.getHost()).endsWith(".invalid");
            assertThat(url.getRawQuery()).contains("X-Amz-Expires=900", "X-Amz-SignedHeaders=host", "X-Amz-Signature=");
            assertThat(Instant.parse(photo.path("expiresAt").asText()))
                    .isBetween(before.plusSeconds(899), Instant.now().plusSeconds(901));
        }
    }

    @Test
    void existingPlaceWithoutPhotosReturnsEmptyAndNeverInheritsBuildingPhotos() throws Exception {
        Target building = building();
        Target facility = facility(building);
        photo(building.id(), 0, "building-only.jpg");

        assertThat(single(facility.id()).path("photos").isEmpty()).isTrue();
        verify(storage, never()).generateDownloadUrl(anyString());
    }

    @Test
    void missingPlaceIs404RatherThanAnEmptyPhotoCollection() throws Exception {
        mvc.perform(get("/api/places/{placeId}/photos", UUID.randomUUID()))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error.code").value("PLACE_NOT_FOUND"));
        verify(storage, never()).generateDownloadUrl(anyString());
    }

    @Test
    void batchDeduplicatesInFirstRequestOrderAndSeparatesMissingPlacesFromUnregisteredPhotos() throws Exception {
        Target first = building();
        Target empty = facility(first);
        Target last = building();
        UUID missingA = UUID.randomUUID(), missingB = UUID.randomUUID();
        photo(first.id(), 0, "one.jpg");
        photo(last.id(), 2, "last-second.jpg");
        photo(last.id(), 1, "last-first.jpg");

        JsonNode response = batch(String.join(",", last.id().toString(), missingB.toString(), first.id().toString(),
                last.id().toString(), empty.id().toString(), missingA.toString(), missingB.toString()));

        assertThat(fields(response)).containsExactlyInAnyOrder("items", "missingPlaceIds");
        List<String> found = new ArrayList<>();
        response.path("items").forEach(item -> found.add(item.path("placeId").asText()));
        assertThat(found).containsExactly(last.id().toString(), first.id().toString(), empty.id().toString());
        assertThat(photoPaths(response.path("items").get(0))).containsExactly("last-first.jpg", "last-second.jpg");
        assertThat(photoPaths(response.path("items").get(1))).containsExactly("one.jpg");
        assertThat(response.path("items").get(2).path("photos").isEmpty()).isTrue();
        assertThat(texts(response.path("missingPlaceIds"))).containsExactly(missingB.toString(), missingA.toString());
    }

    @Test
    void batchOfOneHundredMissingPlacesIsAValidEmptyResult() throws Exception {
        List<String> ids = IntStream.range(0, 100).mapToObj(index -> UUID.randomUUID().toString()).toList();
        JsonNode response = batch(String.join(",", ids));
        assertThat(response.path("items").isEmpty()).isTrue();
        assertThat(texts(response.path("missingPlaceIds"))).isEqualTo(ids);
        verify(storage, never()).generateDownloadUrl(anyString());
    }

    @ParameterizedTest
    @ValueSource(strings = { "", " ", "not-a-uuid", ",", "00000000-0000-0000-0000-000000000001,",
            ",00000000-0000-0000-0000-000000000001" })
    void rejectsMalformedBatchInput(String ids) throws Exception {
        mvc.perform(get("/api/place-photos").param("placeIds", ids))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("INVALID_PARAMETER"));
    }

    @Test
    void rejectsMissingBatchParameterInvalidSingleIdAndMoreThanOneHundredInputEntries() throws Exception {
        mvc.perform(get("/api/place-photos"))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.error.code").value("INVALID_PARAMETER"));
        mvc.perform(get("/api/places/not-a-uuid/photos"))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.error.code").value("INVALID_PARAMETER"));
        String repeated = String.join(",", java.util.Collections.nCopies(101, UUID.randomUUID().toString()));
        mvc.perform(get("/api/place-photos").param("placeIds", repeated))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.error.code").value("INVALID_PARAMETER"));
    }

    @Test
    void signerFailureUsesTheExistingErrorEnvelopeWithoutReturningPartialPhotoLists() throws Exception {
        Target target = building();
        photo(target.id(), 0, "good.jpg");
        photo(target.id(), 1, "failure.jpg");
        doThrow(new CustomException(ErrorCode.STORAGE_PRESIGN_FAILED)).when(storage).generateDownloadUrl("failure.jpg");

        mvc.perform(get("/api/places/{placeId}/photos", target.id()))
                .andExpect(status().isInternalServerError())
                .andExpect(jsonPath("$.error.code").value("STORAGE_PRESIGN_FAILED"))
                .andExpect(jsonPath("$.photos").doesNotExist());
        mvc.perform(get("/api/place-photos").param("placeIds", target.id().toString()))
                .andExpect(status().isInternalServerError())
                .andExpect(jsonPath("$.error.code").value("STORAGE_PRESIGN_FAILED"))
                .andExpect(jsonPath("$.items").doesNotExist());
    }

    @Test
    void replacingRepresentativeAndContentThenArchivingAndDeletingItsNodePreservesPhotoMapping() throws Exception {
        Target building = building();
        Target facility = facility(building);
        photo(facility.id(), 0, "facilities/stable.jpg");
        long newDoor = node("새 출입구", "POI", building.nodeId());
        changeFacility(facility.id(), building.id(), 0L, "ACTIVE", List.of(member(newDoor)),
                new FacilityInput("CAFE", true, "갱신된 소개", "09:00-18:00", null, null, null));
        jdbc.update("UPDATE node SET name='바뀐 물리 노드 이름' WHERE id=?", newDoor);
        commands.beforeDelete(List.of(facility.nodeId()));
        jdbc.update("DELETE FROM node WHERE id=?", facility.nodeId());

        assertThat(jdbc.queryForObject("SELECT legacy_node_id FROM place WHERE id=?", Long.class, facility.id()))
                .isEqualTo(newDoor);
        assertThat(jdbc.queryForObject("SELECT introduction FROM place_facility_profile WHERE place_id=?",
                String.class, facility.id())).isEqualTo("갱신된 소개");
        assertThat(photoPaths(single(facility.id()))).containsExactly("facilities/stable.jpg");

        changeFacility(facility.id(), building.id(), 1L, "ARCHIVED", List.of(), null);
        commands.beforeDelete(List.of(newDoor));
        jdbc.update("DELETE FROM node WHERE id=?", newDoor);
        assertThat(photoPaths(single(facility.id()))).containsExactly("facilities/stable.jpg");
        assertThat(photoPaths(batch(facility.id().toString()).path("items").get(0)))
                .containsExactly("facilities/stable.jpg");
    }

    @ParameterizedTest
    @ValueSource(strings = { "duplicate-order", "duplicate-key", "negative-order", "blank-key", "whitespace-key",
            "empty-key", "unknown-place" })
    void migrationRejectsInvalidManualMappings(String invalidCase) {
        Target target = building();
        photo(target.id(), 0, "original.jpg");
        assertThatThrownBy(() -> {
            switch (invalidCase) {
                case "duplicate-order" -> photo(target.id(), 0, "different.jpg");
                case "duplicate-key" -> photo(target.id(), 1, "original.jpg");
                case "negative-order" -> photo(target.id(), -1, "different.jpg");
                case "blank-key" -> photo(target.id(), 1, "   ");
                case "whitespace-key" -> photo(target.id(), 1, "\t\r\n");
                case "empty-key" -> photo(target.id(), 1, "");
                case "unknown-place" -> photo(UUID.randomUUID(), 0, "different.jpg");
                default -> throw new AssertionError(invalidCase);
            }
        }).isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void manualReplacementAndDeletionAffectOnlyTheSelectedPlace() throws Exception {
        Target selected = building(), untouched = building();
        photo(selected.id(), 0, "old.jpg");
        photo(untouched.id(), 0, "untouched.jpg");
        // The SQL registration guide performs this replacement in a single transaction.
        jdbc.update("DELETE FROM place_photo WHERE place_id=?", selected.id());
        photo(selected.id(), 0, "replacement-first.jpg");
        photo(selected.id(), 1, "replacement-second.jpg");
        assertThat(photoPaths(single(selected.id())))
                .containsExactly("replacement-first.jpg", "replacement-second.jpg");
        assertThat(photoPaths(single(untouched.id()))).containsExactly("untouched.jpg");

        jdbc.update("DELETE FROM place_photo WHERE place_id=?", selected.id());
        assertThat(single(selected.id()).path("photos").isEmpty()).isTrue();
        assertThat(photoPaths(single(untouched.id()))).containsExactly("untouched.jpg");
    }

    private JsonNode single(UUID id) throws Exception {
        return mapper.readTree(mvc.perform(get("/api/places/{placeId}/photos", id))
                .andExpect(status().isOk()).andExpect(header().string("Cache-Control", "no-store"))
                .andReturn().getResponse().getContentAsString());
    }

    private JsonNode batch(String ids) throws Exception {
        return mapper.readTree(mvc.perform(get("/api/place-photos").param("placeIds", ids))
                .andExpect(status().isOk()).andExpect(header().string("Cache-Control", "no-store"))
                .andReturn().getResponse().getContentAsString());
    }

    private Target building() {
        long anchor = node("사진 건물", "SYMBOLIC", null);
        UUID id = UUID.randomUUID();
        commands.apply(new ChangeSet(List.of(new PlaceChange(id, null, "BUILDING", "사진 건물",
                null, null, null, null, true, "ACTIVE",
                List.of(new MemberInput(anchor, null, "BUILDING_ANCHOR", true)), List.of(), null))), Map.of());
        return new Target(id, anchor);
    }

    private Target facility(Target building) {
        long door = node("사진 시설", "POI", building.nodeId());
        UUID id = UUID.randomUUID();
        changeFacility(id, building.id(), null, "ACTIVE", List.of(member(door)),
                new FacilityInput("CAFE", true, "최초 소개", null, null, null, null));
        return new Target(id, door);
    }

    private void changeFacility(UUID id, UUID building, Long version, String state,
            List<MemberInput> members, FacilityInput content) {
        commands.apply(new ChangeSet(List.of(new PlaceChange(id, version, "FACILITY", "사진 시설",
                building, "1", 1, "101", true, state, members, List.of(), content))), Map.of());
    }

    private MemberInput member(long nodeId) { return new MemberInput(nodeId, null, "FACILITY_ACCESS", true); }

    private long node(String name, String type, Long parent) {
        return jdbc.queryForObject("""
                INSERT INTO node(name,display_name,node_type,parent_node_id,floor,floor_order,room_number,lat,lng,searchable)
                VALUES (?,?,?,?,'1',1,'101',37.55,126.92,true) RETURNING id
                """, Long.class, name, name, type, parent);
    }

    private void photo(UUID place, int order, String key) {
        jdbc.update("INSERT INTO place_photo(place_id,display_order,object_key) VALUES (?,?,?)", place, order, key);
    }

    private static List<String> photoPaths(JsonNode response) {
        List<String> result = new ArrayList<>();
        response.path("photos").forEach(photo -> {
            String path = URI.create(photo.path("url").asText()).getPath();
            result.add(path.substring(path.indexOf('/', 1) + 1));
        });
        return result;
    }

    private static Set<String> fields(JsonNode node) {
        return node.properties().stream().map(Map.Entry::getKey).collect(Collectors.toSet());
    }

    private static List<String> texts(JsonNode array) {
        List<String> result = new ArrayList<>();
        array.forEach(value -> result.add(value.asText()));
        return result;
    }

    private record Target(UUID id, long nodeId) {}
}
