package com.honggwart.map.domain.layer;

import static org.assertj.core.api.Assertions.*;

import com.honggwart.map.domain.facility.application.AdminFacilityService;
import com.honggwart.map.domain.facility.dao.FacilityRepository;
import com.honggwart.map.domain.facility.domain.Facility;
import com.honggwart.map.domain.node.application.AdminNodeService;
import com.honggwart.map.domain.node.dao.NodeRepository;
import com.honggwart.map.domain.node.domain.Node;
import com.honggwart.map.domain.node.domain.NodeType;
import com.honggwart.map.domain.place.application.PlaceCatalog;
import com.honggwart.map.domain.place.application.PlaceCommands;
import com.honggwart.map.domain.place.application.PlaceCommands.*;
import com.honggwart.map.global.exception.CustomException;
import com.honggwart.map.global.exception.ErrorCode;
import com.honggwart.map.helper.IntegrationTest;
import jakarta.persistence.EntityManager;
import java.util.*;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.annotation.Transactional;

@Transactional
class PlaceAdminLifecycleTest extends IntegrationTest {
    @Autowired AdminNodeService adminNodes;
    @Autowired AdminFacilityService adminFacilities;
    @Autowired NodeRepository nodes;
    @Autowired FacilityRepository facilities;
    @Autowired PlaceCommands commands;
    @Autowired PlaceCatalog catalog;
    @Autowired EntityManager em;

    @Test
    void legacyNodeCoordinatesCanChangeWithoutReplacingPlace() {
        Node node = node("편집할 장소", NodeType.POI);
        UUID placeId = registerPoi(node);

        Node updated = adminNodes.saveNode(node.getId(), node.getName(), 37.552, 126.926,
                node.getFloor(), node.getFloorOrder(), null, node.getNodeType(), node.isSearchable(),
                node.getRoomNumber(), node.getProperties());

        assertThat(updated.getId()).isEqualTo(node.getId());
        assertThat(catalog.forNode(node.getId()).orElseThrow().id()).isEqualTo(placeId);
        assertThat(updated.getLat()).isEqualTo(37.552);
    }

    @Test
    void legacyNodePutRejectsImplicitLogicalRename() {
        Node node = node("편집할 장소", NodeType.POI);
        registerPoi(node);

        assertConflict(() -> adminNodes.saveNode(node.getId(), "다른 이름", node.getLat(), node.getLng(),
                node.getFloor(), node.getFloorOrder(), null, node.getNodeType(), node.isSearchable(),
                node.getRoomNumber(), node.getProperties()));
    }

    @Test
    void legacyNodeDeleteCannotRemoveBuildingAnchor() {
        Node anchor = node("건물 앵커", NodeType.SYMBOLIC);
        em.flush();
        commands.apply(new ChangeSet(List.of(new PlaceChange(UUID.randomUUID(), null, "BUILDING",
                anchor.getName(), null, null, null, null, true, "ACTIVE",
                List.of(new MemberInput(anchor.getId(), null, "BUILDING_ANCHOR", true)), List.of(), null))), Map.of());

        assertConflict(() -> adminNodes.deleteNode(anchor.getId()));
    }

    @Test
    void legacyFacilityPutCannotSplitMultiDoorCategory() {
        Fixture f = facility(2);

        assertConflict(() -> adminFacilities.saveFacility(f.facilities().getFirst(), f.nodes().getFirst(),
                "LIBRARY", true, Map.of()));
    }

    @Test
    void legacyFacilityDeleteCannotDeleteOneCopyOfSharedContent() {
        Fixture f = facility(2);

        assertConflict(() -> adminFacilities.deleteFacility(f.facilities().getFirst()));
    }

    @Test
    void singleDoorFacilityPutUpdatesCategoryAndKeepsCanonicalIntroduction() {
        Fixture f = facility(1);
        adminFacilities.saveFacility(f.facilities().getFirst(), f.nodes().getFirst(), "LIBRARY", true, Map.of("edited", true));

        var content = catalog.facility(f.place()).orElseThrow();
        assertThat(content.category()).isEqualTo("LIBRARY");
        assertThat(content.introduction()).isEqualTo("출처가 있는 시설 소개");
        assertThat(content.legacyFacilityId()).isEqualTo(f.facilities().getFirst());
    }

    private UUID registerPoi(Node node) {
        UUID id = UUID.randomUUID();
        em.flush();
        commands.apply(new ChangeSet(List.of(new PlaceChange(id, null, "POI", node.getName(), null,
                node.getFloor(), node.getFloorOrder(), null, true, "ACTIVE",
                List.of(new MemberInput(node.getId(), null, "POI_ACCESS", true)), List.of(), null))), Map.of());
        return id;
    }
    private Fixture facility(int count) {
        List<Long> nodeIds = new ArrayList<>(), facilityIds = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            Node node = node("편의시설 문 " + i, NodeType.POI);
            Facility facility = facilities.save(Facility.builder().node(node).category("CAFE").onCampus(true).build());
            nodeIds.add(node.getId()); facilityIds.add(facility.getId());
        }
        em.flush();
        UUID id = UUID.randomUUID();
        List<MemberInput> members = nodeIds.stream()
                .map(nodeId -> new MemberInput(nodeId, null, "FACILITY_ACCESS", nodeId.equals(nodeIds.getFirst()))).toList();
        FacilityInput content = new FacilityInput("CAFE", true, "출처가 있는 시설 소개", "09:00-18:00",
                "test-facility-" + id, "https://example.com/source", "1");
        commands.apply(new ChangeSet(List.of(new PlaceChange(id, null, "FACILITY", "편의시설", null,
                "0", 0, null, true, "ACTIVE", members, List.of(), content))), Map.of());
        // The legacy PUT below is a separate request and must not merge stale fixture entities.
        em.clear();
        return new Fixture(id, nodeIds, facilityIds);
    }
    private Node node(String name, NodeType type) {
        return nodes.saveAndFlush(Node.builder().name(name).lat(37.551).lng(126.925).floor("0").floorOrder(0)
                .nodeType(type).searchable(true).build());
    }
    private static void assertConflict(ThrowingCallable action) {
        assertThatThrownBy(action).isInstanceOf(CustomException.class)
                .extracting(error -> ((CustomException) error).getErrorCode()).isEqualTo(ErrorCode.PLACE_CONFLICT);
    }
    private record Fixture(UUID place, List<Long> nodes, List<Long> facilities) {}
}
