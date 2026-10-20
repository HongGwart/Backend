package com.honggwart.map.domain.place;

import static org.assertj.core.api.Assertions.*;

import com.honggwart.map.domain.facility.application.AdminFacilityService;
import com.honggwart.map.domain.place.application.PlaceAdminService;
import com.honggwart.map.domain.place.application.PlaceCatalog;
import com.honggwart.map.domain.place.application.PlaceCommands;
import com.honggwart.map.domain.place.application.PlaceCommands.*;
import com.honggwart.map.domain.place.domain.PlaceView;
import com.honggwart.map.global.exception.CustomException;
import com.honggwart.map.global.exception.ErrorCode;
import com.honggwart.map.helper.IntegrationTest;
import java.util.*;
import java.util.stream.Stream;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;

@Transactional
class PlaceInvariantRegressionTest extends IntegrationTest {
    @Autowired PlaceCommands commands;
    @Autowired PlaceAdminService admin;
    @Autowired PlaceCatalog catalog;
    @Autowired AdminFacilityService facilities;
    @Autowired JdbcTemplate jdbc;

    @ParameterizedTest(name = "{0}: otherBuilding={1}, physicalFloor={2}/{3}")
    @CsvSource({
            "FACILITY, true, 5, 5",
            "POI, true, 5, 5",
            "FACILITY, false, 6, 6",
            "POI, false, 6, 6",
            "FACILITY, false, 5, 6",
            "POI, false, 5, 6"
    })
    void facilitiesAndPoisMustMatchTheirDeclaredBuildingAndFloor(
            String kind, boolean otherBuilding, String physicalFloor, int physicalOrder) {
        Building declared = building(false);
        Building other = otherBuilding ? building(false) : declared;
        long door = node("물리 접근점", "POI", other.anchor(), physicalFloor, physicalOrder);
        String role = "FACILITY".equals(kind) ? "FACILITY_ACCESS" : "POI_ACCESS";
        PlaceChange mismatched = new PlaceChange(UUID.randomUUID(), null, kind, "장소", declared.id(),
                "5", 5, null, true, "ACTIVE", List.of(member(door, role)), List.of(), null);

        assertError(() -> apply(mismatched), ErrorCode.PLACE_CONFLICT);
    }

    @Test
    void aSourceBackedBuildingCannotSilentlyReplaceItsAnchor() {
        Building building = building(true);
        long unrelatedAnchor = node("다른 상징 노드", "SYMBOLIC", null, "0", 0);
        PlaceView original = catalog.find(building.id()).orElseThrow();
        PlaceChange rebound = new PlaceChange(original.id(), original.version(), original.kind(),
                original.displayName(), null, null, null, null, original.searchable(), original.status(),
                List.of(member(unrelatedAnchor, "BUILDING_ANCHOR")), original.aliases(), null);

        assertError(() -> apply(rebound), ErrorCode.PLACE_CONFLICT);
    }

    @Test
    void aLegacyFacilityPutInvalidatesPreviouslyReadPlaceVersion() {
        Building building = building(false);
        long door = node("카페 문", "POI", building.anchor(), "5", 5);
        long facilityId = jdbc.queryForObject(
                "insert into facility(node_id,category,on_campus) values(?,'CAFE',true) returning id", Long.class, door);
        UUID placeId = UUID.randomUUID();
        FacilityInput originalContent = new FacilityInput("CAFE", true, "보존할 시설 원문", "09:00-18:00",
                "facility:" + facilityId, "https://example.test/facility", "v1");
        apply(new PlaceChange(placeId, null, "FACILITY", "카페", building.id(), "5", 5, null, true,
                "ACTIVE", List.of(member(door, "FACILITY_ACCESS")), List.of(), originalContent));
        PlaceView before = catalog.find(placeId).orElseThrow();

        facilities.saveFacility(facilityId, door, "LIBRARY", true, Map.of());

        PlaceView after = catalog.find(placeId).orElseThrow();
        assertThat(after.version()).isGreaterThan(before.version());
        assertThat(catalog.facility(placeId).orElseThrow().category()).isEqualTo("LIBRARY");
        assertThat(catalog.facility(placeId).orElseThrow().introduction()).isEqualTo("보존할 시설 원문");
        PlaceChange stale = new PlaceChange(placeId, before.version(), before.kind(), before.displayName(),
                before.buildingPlaceId(), before.floor(), before.floorOrder(), before.roomNumber(), before.searchable(),
                before.status(), List.of(member(door, "FACILITY_ACCESS")), before.aliases(), originalContent);
        assertError(() -> apply(stale), ErrorCode.PLACE_CONFLICT);
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("malformedChanges")
    void malformedChangeRequestsProduceParameterErrorsBeforeDependencyDiscovery(String description, ChangeSet changes) {
        assertError(() -> admin.change(changes, Map.of()), ErrorCode.INVALID_PARAMETER);
    }

    private static Stream<Arguments> malformedChanges() {
        UUID id = UUID.randomUUID();
        MemberInput valid = member(1L, "POI_ACCESS");
        return Stream.of(
                Arguments.of("missing change set", null),
                Arguments.of("missing places", new ChangeSet(null)),
                Arguments.of("empty places", new ChangeSet(List.of())),
                Arguments.of("null place", new ChangeSet(Collections.singletonList(null))),
                Arguments.of("missing place id", new ChangeSet(List.of(poiChange(null, List.of(valid))))),
                Arguments.of("missing members", new ChangeSet(List.of(poiChange(id, null)))),
                Arguments.of("null member", new ChangeSet(List.of(poiChange(id, Collections.singletonList(null))))),
                Arguments.of("member with no reference", new ChangeSet(List.of(poiChange(id,
                        List.of(new MemberInput(null, null, "POI_ACCESS", true)))))),
                Arguments.of("member with two references", new ChangeSet(List.of(poiChange(id,
                        List.of(new MemberInput(1L, UUID.randomUUID(), "POI_ACCESS", true))))))
        );
    }

    private static PlaceChange poiChange(UUID id, List<MemberInput> members) {
        return new PlaceChange(id, null, "POI", "검증용 장소", null, "0", 0, null, true,
                "ACTIVE", members, List.of(), null);
    }

    private Building building(boolean withProfile) {
        long anchor = node("검증용 건물", "SYMBOLIC", null, "0", 0);
        if (withProfile) {
            jdbc.update("""
                    insert into building_profile(building_node_id,building_code,building_name,introduction,
                        source_record_key,source_url,source_version,imported_at)
                    values(?,?,'검증용 건물','보존할 건물 원문',?,'https://example.test/building','v1',now())
                    """, anchor, "INVAR" + anchor, "building:" + anchor);
        }
        UUID id = UUID.randomUUID();
        apply(new PlaceChange(id, null, "BUILDING", "검증용 건물", null, null, null, null, true,
                "ACTIVE", List.of(member(anchor, "BUILDING_ANCHOR")), List.of(), null));
        return new Building(id, anchor);
    }

    private long node(String name, String type, Long parent, String floor, int floorOrder) {
        return jdbc.queryForObject("""
                insert into node(name,display_name,node_type,parent_node_id,floor,floor_order,lat,lng,searchable)
                values(?,?,?,?,?,?,37.55,126.92,true) returning id
                """, Long.class, name, name, type, parent, floor, floorOrder);
    }
    private static MemberInput member(long nodeId, String role) { return new MemberInput(nodeId, null, role, true); }
    private void apply(PlaceChange change) { commands.apply(new ChangeSet(List.of(change)), Map.of()); }
    private static void assertError(ThrowingCallable action, ErrorCode expected) {
        assertThatThrownBy(action).isInstanceOf(CustomException.class)
                .extracting(error -> ((CustomException) error).getErrorCode()).isEqualTo(expected);
    }
    private record Building(UUID id, long anchor) {}
}
