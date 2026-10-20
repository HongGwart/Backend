package com.honggwart.map.domain.placeinfo;

import static org.assertj.core.api.Assertions.*;

import com.honggwart.map.domain.node.domain.*;
import com.honggwart.map.domain.node.dao.NodeRepository;
import com.honggwart.map.domain.facility.domain.Facility;
import com.honggwart.map.domain.facility.dao.FacilityRepository;
import com.honggwart.map.domain.placeinfo.application.PlaceInfoService;
import com.honggwart.map.domain.placeinfo.dao.*;
import com.honggwart.map.domain.placeinfo.domain.*;
import com.honggwart.map.domain.placeinfo.dto.PlaceInfoDtos.FacilityCount;
import com.honggwart.map.helper.RepositoryTest;
import java.time.LocalDateTime;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

@Import({PlaceInfoService.class, PlaceInfoReadRepository.class, com.honggwart.map.domain.place.application.PlaceCatalog.class})
class PlaceInfoInventoryTest extends RepositoryTest {
    @Autowired NodeRepository nodes;
    @Autowired FacilityRepository facilities;
    @Autowired BuildingProfileRepository buildings;
    @Autowired FacilityProfileRepository profiles;
    @Autowired PlaceInfoService service;
    @Autowired JdbcTemplate jdbc;

    @Test
    void unverifiedInventoryIsUnknownAndVerifiedEmptyInventoryIsEmpty() {
        Node building = building(false);
        assertThat(service.building("INVENTORY").facilityCounts()).isNull();
        BuildingProfile profile = buildings.findById(building.getId()).orElseThrow();
        profile.setFacilityInventoryComplete(true);
        buildings.flush();
        assertThat(service.building("INVENTORY").facilityCounts()).isEmpty();
    }

    @Test
    void countsExplicitSourceGroupsOnceEvenWhenAPlaceHasSeveralDoorsAndNestedParents() {
        Node building = building(true);
        Node floor = node("층", NodeType.SYMBOLIC, building);
        facility(floor, "CAFE", "cafe-one", true);
        facility(floor, "CAFE", "cafe-one", true);
        facility(building, "CAFE", "cafe-two", true);
        facility(building, "PRINTER", "printer-one", true);
        facility(building, "CAFE", "off-campus", false);
        certifyInventory(building);
        assertThat(service.building("INVENTORY").facilityCounts()).containsExactly(
                new FacilityCount("CAFE", 2), new FacilityCount("PRINTER", 1));
    }

    @Test
    void unprofiledFacilityPreventsPublishingPartialCounts() {
        Node building = building(true);
        facility(building, "CAFE", "known", true);
        facility(building, "PRINTER", null, true);
        certifyInventory(building);
        assertThat(service.building("INVENTORY").facilityCounts()).isNull();
    }

    @Test
    void inconsistentCategoryWithinOneSourceGroupIsNotCountedAsValidInventory() {
        Node building = building(true);
        facility(building, "CAFE", "same", true);
        facility(building, "PRINTER", "same", true);
        certifyInventory(building);
        assertThat(service.building("INVENTORY").facilityCounts()).isNull();
    }

    @ParameterizedTest
    @ValueSource(strings = {"deleteFacility", "deleteNode", "transferNode", "changeCategory", "changeOnCampus"})
    void inventoryChangingEditsInvalidateThePreviousReview(String operation) {
        Node building = building(false);
        facility(building, "CAFE", "known", true);
        certifyInventory(building);
        assertThat(service.building("INVENTORY").facilityCounts()).containsExactly(new FacilityCount("CAFE", 1));
        long nodeId = jdbc.queryForObject("select id from node where parent_node_id=?", Long.class, building.getId());
        switch (operation) {
            case "deleteFacility" -> jdbc.update("delete from facility where node_id=?", nodeId);
            case "deleteNode" -> jdbc.update("delete from node where id=?", nodeId);
            case "transferNode" -> jdbc.update("update node set parent_node_id=null where id=?", nodeId);
            case "changeCategory" -> jdbc.update("update facility set category='PRINTER' where node_id=?", nodeId);
            case "changeOnCampus" -> jdbc.update("update facility set on_campus=false where node_id=?", nodeId);
        }
        assertThat(service.building("INVENTORY").facilityCounts()).isNull();
    }

    private void certifyInventory(Node building) {
        jdbc.update("update building_profile set facility_inventory_complete=true where building_node_id=?", building.getId());
    }

    private Node building(boolean complete) {
        Node building = node("INVENTORY동", NodeType.SYMBOLIC, null);
        buildings.saveAndFlush(BuildingProfile.builder().buildingNodeId(building.getId())
                .buildingCode("INVENTORY").buildingName("검증용 건물")
                .facilityInventoryComplete(complete).sourceRecordKey("building:inventory")
                .sourceUrl("https://example.com/source").sourceVersion("test")
                .importedAt(LocalDateTime.now()).build());
        return building;
    }

    private Node node(String name, NodeType type, Node parent) {
        return nodes.saveAndFlush(Node.builder().name(name).nodeType(type).parentNode(parent)
                .floor("L").floorOrder(1).lat(37.55).lng(126.92).build());
    }

    private void facility(Node parent, String category, String sourceKey, boolean onCampus) {
        Facility facility = facilities.saveAndFlush(Facility.builder().node(node("시설", NodeType.POI, parent))
                .category(category).onCampus(onCampus).build());
        if (sourceKey != null) profiles.saveAndFlush(FacilityProfile.builder().facilityId(facility.getId())
                .sourceRecordKey(sourceKey).sourceUrl("https://example.com/source").sourceVersion("test")
                .importedAt(LocalDateTime.now()).build());
    }
}
