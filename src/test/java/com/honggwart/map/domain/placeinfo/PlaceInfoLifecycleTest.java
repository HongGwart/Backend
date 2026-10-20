package com.honggwart.map.domain.placeinfo;

import static com.honggwart.map.domain.layer.dto.LayerDtos.*;
import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;

import com.honggwart.map.domain.facility.dao.FacilityRepository;
import com.honggwart.map.domain.facility.domain.Facility;
import com.honggwart.map.domain.layer.application.GraphTransferService;
import com.honggwart.map.domain.layer.application.LayerWorkspaceService;
import com.honggwart.map.domain.layer.domain.LayerKind;
import com.honggwart.map.domain.layer.dto.GraphTransferDtos.Preview;
import com.honggwart.map.domain.layer.dto.GraphTransferDtos.Request;
import com.honggwart.map.domain.node.dao.NodeRepository;
import com.honggwart.map.domain.node.domain.Node;
import com.honggwart.map.domain.placeinfo.application.PlaceInfoService;
import com.honggwart.map.domain.placeinfo.dao.BuildingProfileRepository;
import com.honggwart.map.domain.placeinfo.dao.FacilityProfileRepository;
import com.honggwart.map.domain.placeinfo.dto.PlaceInfoDtos.IntroductionStatus;
import com.honggwart.map.domain.placeinfo.dto.PlaceInfoDtos.PlaceKind;
import com.honggwart.map.helper.IntegrationTest;

import jakarta.persistence.EntityManager;

/** The actual graph-editing services must preserve independently owned content. */
@Transactional
class PlaceInfoLifecycleTest extends IntegrationTest {
    private static final String BUILDING_INTRO = "테스트 건물에서 확인한 소개";
    private static final String FACILITY_INTRO = "테스트 시설에서 확인한 자체 소개";

    @Autowired LayerWorkspaceService workspace;
    @Autowired GraphTransferService transfer;
    @Autowired PlaceInfoService placeInfo;
    @Autowired NodeRepository nodes;
    @Autowired FacilityRepository facilities;
    @Autowired BuildingProfileRepository buildingProfiles;
    @Autowired FacilityProfileRepository facilityProfiles;
    @Autowired JdbcTemplate jdbc;
    @Autowired EntityManager em;

    @Test
    void replacingSnapshotPropertiesKeepsNodeIdentityAndBothSourcesOfIntroduction() {
        Fixture fixture = fixture();
        Map<String, Object> facilityFeature = features(fixture.snapshot()).stream()
                .filter(feature -> "테스트 시설".equals(properties(feature).get("name"))).findFirst().orElseThrow();
        properties(facilityFeature).put("name", "편집한 시설 이름");
        properties(facilityFeature).put("data", Map.of("editedGraphProperty", true));

        Snapshot updated = workspace.saveSnapshot(fixture.layer().id(),
                new SnapshotRequest(fixture.snapshot().revision(), fixture.snapshot().geojson(), List.of()));
        em.flush();
        em.clear();

        assertThat(features(updated)).extracting(PlaceInfoLifecycleTest::nodeId)
                .containsExactlyInAnyOrder(fixture.facilityNodeId(), fixture.roomNodeId());
        Node updatedNode = nodes.findById(fixture.facilityNodeId()).orElseThrow();
        assertThat(updatedNode.getProperties()).containsExactly(Map.entry("editedGraphProperty", true));
        assertThat(placeInfo.place(fixture.facilityNodeId()).introduction()).isEqualTo(FACILITY_INTRO);
        assertThat(placeInfo.place(fixture.roomNodeId()).introduction()).isEqualTo(BUILDING_INTRO);
        assertThat(facilityProfiles.findById(fixture.facilityId()).orElseThrow().getSourceRecordKey())
                .isEqualTo("test-facility:" + fixture.facilityId());
        assertThat(buildingProfiles.findById(fixture.layer().buildingNodeId())).isPresent();
    }

    @Test
    void copyingFloorDoesNotCopyFacilityClassificationProfilesOrSourceBindings() {
        Fixture fixture = fixture();
        long beforeFacilityProfiles = facilityProfiles.count();
        String suffix = suffix();
        Summary copied = workspace.copy(fixture.layer().id(), new CopyRequest("복사-" + suffix,
                "COPY" + suffix, "복사 건물", "2", 2, fixture.snapshot().revision()));
        em.flush();
        em.clear();

        List<Node> copiedNodes = nodes.findAllByLayerIdOrderById(copied.id());
        assertThat(copiedNodes).hasSize(2);
        assertThat(copiedNodes).extracting(Node::getId)
                .doesNotContain(fixture.facilityNodeId(), fixture.roomNodeId());
        for (Node copiedNode : copiedNodes) {
            assertThat(facilities.findByNodeId(copiedNode.getId())).isEmpty();
            assertThat(placeInfo.place(copiedNode.getId()).introduction()).isNull();
            assertThat(placeInfo.place(copiedNode.getId()).introductionStatus()).isEqualTo(IntroductionStatus.UNRESOLVED);
        }
        assertThat(facilityProfiles.count()).isEqualTo(beforeFacilityProfiles);
        assertThat(buildingProfiles.findById(copied.buildingNodeId())).isEmpty();
        assertThat(placeInfo.place(fixture.facilityNodeId()).introduction()).isEqualTo(FACILITY_INTRO);
    }

    @Test
    void removingPointFromSnapshotCascadesFacilityContentWithoutDeletingBuildingContent() {
        Fixture fixture = fixture();
        features(fixture.snapshot()).removeIf(feature -> nodeId(feature) == fixture.facilityNodeId());
        // Fixture creation and snapshot deletion are separate requests in production.
        // Do not keep its Facility entity managed while the database cascades node deletion.
        em.flush();
        em.clear();

        workspace.saveSnapshot(fixture.layer().id(),
                new SnapshotRequest(fixture.snapshot().revision(), fixture.snapshot().geojson(), List.of()));
        em.flush();
        em.clear();

        assertThat(nodes.findById(fixture.facilityNodeId())).isEmpty();
        assertThat(facilities.findById(fixture.facilityId())).isEmpty();
        assertThat(facilityProfiles.findById(fixture.facilityId())).isEmpty();
        assertThat(buildingProfiles.findById(fixture.layer().buildingNodeId())).isPresent();
        assertThat(placeInfo.place(fixture.roomNodeId()).introduction()).isEqualTo(BUILDING_INTRO);
    }

    @Test
    void deletingLayerCascadesOwnedFacilityProfilesAndLeavesBuildingProfile() {
        Fixture fixture = fixture();
        // Model the new request's persistence context; the fixture's Facility must not
        // retain a managed reference to a Node that this operation removes via cascade.
        em.flush();
        em.clear();

        workspace.delete(fixture.layer().id(),
                new DeleteRequest(fixture.layer().name(), fixture.snapshot().revision()));
        em.flush();
        em.clear();

        assertThat(nodes.findById(fixture.facilityNodeId())).isEmpty();
        assertThat(nodes.findById(fixture.roomNodeId())).isEmpty();
        assertThat(facilityProfiles.findById(fixture.facilityId())).isEmpty();
        assertThat(buildingProfiles.findById(fixture.layer().buildingNodeId())).isPresent();
        assertThat(placeInfo.place(fixture.layer().buildingNodeId()).introduction()).isEqualTo(BUILDING_INTRO);
    }

    @Test
    void sharedGraphTransferKeepsFacilityContentButStopsRoomBuildingInheritance() {
        Fixture fixture = fixture();
        Summary shared = workspace.create(new CreateRequest("공용-" + suffix(), null, null, null, null,
                LayerKind.SHARED_PATHS, null));
        em.flush();
        em.clear();

        List<Long> selected = List.of(fixture.facilityNodeId(), fixture.roomNodeId());
        Preview preview = transfer.preview(new Request(shared.id(), selected, List.of(), null, null));
        transfer.execute(new Request(shared.id(), selected, List.of(), preview.expectedRevisions(), preview.previewToken()));
        em.flush();
        em.clear();

        for (long id : selected) {
            Node moved = nodes.findById(id).orElseThrow();
            assertThat(moved.getLayer().getId()).isEqualTo(shared.id());
            assertThat(moved.getParentNode()).isNull();
            assertThat(moved.getFloor()).isEqualTo("0");
            assertThat(moved.getFloorOrder()).isZero();
        }
        var facilityInfo = placeInfo.place(fixture.facilityNodeId());
        assertThat(facilityInfo.kind()).isEqualTo(PlaceKind.FACILITY);
        assertThat(facilityInfo.building()).isNull();
        assertThat(facilityInfo.introduction()).isEqualTo(FACILITY_INTRO);
        assertThat(facilityInfo.introductionSourceNodeId()).isEqualTo(fixture.facilityNodeId());
        assertThat(facilityProfiles.findById(fixture.facilityId())).isPresent();
        var roomInfo = placeInfo.place(fixture.roomNodeId());
        assertThat(roomInfo.kind()).isEqualTo(PlaceKind.ROOM);
        assertThat(roomInfo.building()).isNull();
        assertThat(roomInfo.introduction()).isNull();
        assertThat(roomInfo.introductionStatus()).isEqualTo(IntroductionStatus.UNRESOLVED);
    }

    private Fixture fixture() {
        String suffix = suffix();
        Summary layer = workspace.create(new CreateRequest("소개 수명주기-" + suffix, "LIFE" + suffix,
                "소개 테스트 건물", "L", 1));
        Snapshot snapshot = workspace.saveSnapshot(layer.id(), new SnapshotRequest(layer.revision(),
                collection(point("테스트 시설", "201", 126.925), point("일반 호실", "101", 126.926)), List.of()));
        em.flush();
        long facilityNodeId = featureNode(snapshot, "테스트 시설");
        long roomNodeId = featureNode(snapshot, "일반 호실");
        Facility facility = facilities.saveAndFlush(Facility.builder()
                .node(nodes.findById(facilityNodeId).orElseThrow()).category("CAFE").onCampus(true).build());
        jdbc.update("""
                INSERT INTO building_profile(building_node_id, building_code, building_name, introduction,
                    source_record_key, source_url, source_version, imported_at)
                VALUES (?, ?, ?, ?, ?, 'https://example.test/lifecycle', 'test-only', current_timestamp)
                """, layer.buildingNodeId(), layer.buildingCode(), layer.buildingName(), BUILDING_INTRO,
                "test-building:" + layer.buildingNodeId());
        jdbc.update("""
                INSERT INTO facility_profile(facility_id, introduction, source_record_key, source_url, source_version, imported_at)
                VALUES (?, ?, ?, 'https://example.test/lifecycle', 'test-only', current_timestamp)
                """, facility.getId(), FACILITY_INTRO, "test-facility:" + facility.getId());
        return new Fixture(layer, snapshot, facilityNodeId, roomNodeId, facility.getId());
    }

    private static long featureNode(Snapshot snapshot, String name) {
        return features(snapshot).stream().filter(feature -> name.equals(properties(feature).get("name")))
                .mapToLong(PlaceInfoLifecycleTest::nodeId).findFirst().orElseThrow();
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> features(Snapshot snapshot) {
        return (List<Map<String, Object>>) snapshot.geojson().get("features");
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> properties(Map<String, Object> feature) {
        return (Map<String, Object>) feature.get("properties");
    }

    @SuppressWarnings("unchecked")
    private static long nodeId(Map<String, Object> feature) {
        return ((Number) ((Map<String, Object>) properties(feature).get("overlayable")).get("nodeId")).longValue();
    }

    private static Map<String, Object> point(String name, String room, double longitude) {
        Map<String, Object> feature = new LinkedHashMap<>();
        feature.put("type", "Feature");
        feature.put("id", UUID.randomUUID().toString());
        feature.put("properties", new LinkedHashMap<>(Map.of("name", name, "roomNumber", room,
                "nodeType", "POI", "searchable", true, "data", Map.of("editorProperty", "initial"))));
        feature.put("geometry", new LinkedHashMap<>(Map.of("type", "Point", "coordinates", List.of(longitude, 37.551))));
        return feature;
    }

    @SafeVarargs
    private static Map<String, Object> collection(Map<String, Object>... features) {
        return new LinkedHashMap<>(Map.of("type", "FeatureCollection", "features", new ArrayList<>(List.of(features))));
    }

    private static String suffix() { return UUID.randomUUID().toString().substring(0, 8).toUpperCase(); }
    private record Fixture(Summary layer, Snapshot snapshot, long facilityNodeId, long roomNodeId, long facilityId) {}
}
