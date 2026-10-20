package com.honggwart.map.domain.placeinfo;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.LocalDateTime;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataIntegrityViolationException;

import com.honggwart.map.domain.facility.application.AdminFacilityService;
import com.honggwart.map.domain.facility.dao.FacilityRepository;
import com.honggwart.map.domain.facility.domain.Facility;
import com.honggwart.map.domain.node.dao.NodeRepository;
import com.honggwart.map.domain.node.domain.Node;
import com.honggwart.map.domain.node.domain.NodeType;
import com.honggwart.map.domain.placeinfo.dao.BuildingProfileRepository;
import com.honggwart.map.domain.placeinfo.dao.FacilityProfileRepository;
import com.honggwart.map.domain.placeinfo.domain.BuildingProfile;
import com.honggwart.map.domain.placeinfo.domain.FacilityProfile;
import com.honggwart.map.helper.RepositoryTest;
import com.honggwart.map.global.exception.CustomException;
import com.honggwart.map.global.exception.ErrorCode;

import jakarta.persistence.EntityManager;
import jakarta.persistence.OptimisticLockException;

@Import({AdminFacilityService.class, com.honggwart.map.domain.place.application.PlaceCommands.class, com.honggwart.map.domain.place.application.PlaceCatalog.class})
class PlaceProfilePersistenceTest extends RepositoryTest {
    private static final LocalDateTime IMPORTED_AT = LocalDateTime.of(2026, 10, 20, 12, 0);
    private static final String SOURCE_URL = "https://www.notion.so/3fe449db63b280ffb724e45ab359476b";

    @Autowired NodeRepository nodes;
    @Autowired FacilityRepository facilities;
    @Autowired BuildingProfileRepository buildingProfiles;
    @Autowired FacilityProfileRepository facilityProfiles;
    @Autowired AdminFacilityService adminFacilityService;
    @Autowired EntityManager em;

    @Test
    void storesSourceContentWithoutChangingGraphNameAndPreservesNullIntroduction() {
        Node building = node("R동", NodeType.SYMBOLIC);
        BuildingProfile value = buildingProfile(building.getId(), "R");
        value.setBuildingName("홍문관");
        value.setMainEntranceText("정문(로비층)");
        value.setOperatingHoursText("05:00-23:00");
        buildingProfiles.saveAndFlush(value);
        em.clear();

        BuildingProfile stored = buildingProfiles.findByBuildingCode("R").orElseThrow();
        assertThat(stored.getBuildingNodeId()).isEqualTo(building.getId());
        assertThat(stored.getBuildingName()).isEqualTo("홍문관");
        assertThat(stored.getIntroduction()).isNull();
        assertThat(stored.getMainEntranceText()).isEqualTo("정문(로비층)");
        assertThat(stored.getOperatingHoursText()).isEqualTo("05:00-23:00");
        assertThat(stored.isFacilityInventoryComplete()).isFalse();
        assertThat(stored.getSourceRecordKey()).isEqualTo("building:R");
        assertThat(stored.getSourceUrl()).isEqualTo(SOURCE_URL);
        assertThat(stored.getSourceVersion()).isEqualTo("2026-10-20");
        assertThat(stored.getImportedAt()).isEqualTo(IMPORTED_AT);
        assertThat(stored.getCreatedAt()).isNotNull();
        assertThat(stored.getUpdatedAt()).isNotNull();
        assertThat(stored.getVersion()).isZero();
        assertThat(nodes.findById(building.getId()).orElseThrow().getName()).isEqualTo("R동");
    }

    @Test
    void existingFacilityReplacementPreservesIndependentContent() {
        Node node = node("시설", NodeType.POI);
        Facility facility = facilities.saveAndFlush(Facility.builder()
                .node(node).category("CAFE").onCampus(true).build());
        FacilityProfile profile = facilityProfile(facility.getId(), "facility:verified-source");
        profile.setIntroduction("확인된 시설 소개");
        profile.setOperatingHoursText("09:00-18:00");
        facilityProfiles.saveAndFlush(profile);
        em.clear();

        adminFacilityService.saveFacility(facility.getId(), node.getId(), "PRINTER", true,
                Map.of("note", "category edit"));
        em.flush();
        em.clear();

        FacilityProfile stored = facilityProfiles.findById(facility.getId()).orElseThrow();
        assertThat(stored.getIntroduction()).isEqualTo("확인된 시설 소개");
        assertThat(stored.getOperatingHoursText()).isEqualTo("09:00-18:00");
        assertThat(stored.getSourceRecordKey()).isEqualTo("facility:verified-source");
        assertThat(stored.getVersion()).isZero();
        assertThat(facilities.findById(facility.getId()).orElseThrow().getCategory()).isEqualTo("PRINTER");
    }

    @Test
    void sourceRecordCanExplicitlyCoverSeveralFacilityNodes() {
        for (int i = 0; i < 2; i++) {
            Facility facility = facilities.saveAndFlush(Facility.builder()
                    .node(node("시설 문 " + i, NodeType.POI)).category("CAFE").onCampus(true).build());
            facilityProfiles.saveAndFlush(facilityProfile(facility.getId(), "facility:shared-source"));
        }
        em.clear();

        assertThat(facilityProfiles.findAllBySourceRecordKey("facility:shared-source"))
                .hasSize(2).allSatisfy(profile -> assertThat(profile.getIntroduction()).isNull());
    }

    @Test
    void buildingAnchorDeletionCannotCascadeItsIntroduction() {
        Node building = node("검증 건물", NodeType.SYMBOLIC);
        buildingProfiles.saveAndFlush(buildingProfile(building.getId(), "TEST"));
        assertThatThrownBy(() -> em.createNativeQuery("DELETE FROM node WHERE id=:id")
            .setParameter("id",building.getId()).executeUpdate()).isInstanceOf(org.hibernate.exception.ConstraintViolationException.class);
    }

    @Test
    void unmappedLegacyFacilityDeletionRetainsItsPreMigrationContract() {
        Node poi = node("검증 시설", NodeType.POI);
        Facility facility = facilities.saveAndFlush(Facility.builder().node(poi).category("CAFE").onCampus(true).build());
        facilityProfiles.saveAndFlush(facilityProfile(facility.getId(), "facility:delete"));
        em.createNativeQuery("DELETE FROM node WHERE id=:id").setParameter("id",poi.getId()).executeUpdate();
        em.clear();
        assertThat(facilities.findById(facility.getId())).isEmpty();
        assertThat(facilityProfiles.findById(facility.getId())).isEmpty();
    }

    @Test
    void deletingFacilityRemovesOnlyItsProfileAndKeepsTheNode() {
        Node poi = node("유지할 노드", NodeType.POI);
        Facility facility = facilities.saveAndFlush(Facility.builder()
                .node(poi).category("CAFE").onCampus(true).build());
        facilityProfiles.saveAndFlush(facilityProfile(facility.getId(), "facility:delete-only"));

        adminFacilityService.deleteFacility(facility.getId());
        em.flush();
        em.clear();

        assertThat(facilityProfiles.findById(facility.getId())).isEmpty();
        assertThat(nodes.findById(poi.getId())).isPresent();
    }

    @Test
    void rejectsDuplicateBuildingCodes() {
        buildingProfiles.saveAndFlush(buildingProfile(node("첫 건물", NodeType.SYMBOLIC).getId(), "DUP"));
        BuildingProfile duplicate = buildingProfile(node("다른 건물", NodeType.SYMBOLIC).getId(), "DUP");

        assertThatThrownBy(() -> buildingProfiles.saveAndFlush(duplicate))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void rejectsMultipleFacilitiesForOneNode() {
        Node node = node("중복 검증", NodeType.POI);
        facilities.saveAndFlush(Facility.builder().node(node).category("CAFE").onCampus(true).build());

        assertThatThrownBy(() -> facilities.saveAndFlush(Facility.builder()
                .node(node).category("PRINTER").onCampus(true).build()))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void adminRejectsDuplicateFacilitiesAndRegisteredBuildingTargetsWithDomainConflict() {
        Node node = node("시설", NodeType.POI);
        adminFacilityService.saveFacility(null, node.getId(), "CAFE", true, Map.of());
        assertThatThrownBy(() -> adminFacilityService.saveFacility(null, node.getId(), "PRINTER", true, Map.of()))
                .isInstanceOf(CustomException.class)
                .extracting(error -> ((CustomException) error).getErrorCode()).isEqualTo(ErrorCode.PLACE_INFO_CONFLICT);

        Node building = node("건물", NodeType.SYMBOLIC);
        buildingProfiles.saveAndFlush(buildingProfile(building.getId(), "BUILDING"));
        assertThatThrownBy(() -> adminFacilityService.saveFacility(null, building.getId(), "CAFE", true, Map.of()))
                .isInstanceOf(CustomException.class)
                .extracting(error -> ((CustomException) error).getErrorCode()).isEqualTo(ErrorCode.PLACE_INFO_CONFLICT);
    }

    @Test
    void adminCannotMoveExistingContentToAnotherFacilityNode() {
        Node original = node("시설 원본", NodeType.POI), other = node("다른 시설", NodeType.POI);
        Facility facility = facilities.saveAndFlush(Facility.builder().node(original).category("CAFE").onCampus(true).build());
        facilityProfiles.saveAndFlush(facilityProfile(facility.getId(), "facility:protected"));
        em.clear();
        assertThatThrownBy(() -> adminFacilityService.saveFacility(facility.getId(), other.getId(), "CAFE", true, Map.of()))
                .isInstanceOf(CustomException.class)
                .extracting(error -> ((CustomException) error).getErrorCode()).isEqualTo(ErrorCode.PLACE_INFO_CONFLICT);
    }

    @Test
    void rejectsBlankIntroductionInsteadOfStoringItAsMissingContent() {
        BuildingProfile profile = buildingProfile(node("공란 검증", NodeType.SYMBOLIC).getId(), "BLANK");
        profile.setIntroduction("   ");

        assertThatThrownBy(() -> buildingProfiles.saveAndFlush(profile))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void optimisticVersionRejectsAStaleBuildingProfile() {
        BuildingProfile stale = buildingProfiles.saveAndFlush(
                buildingProfile(node("동시 수정", NodeType.SYMBOLIC).getId(), "LOCK"));
        em.detach(stale);
        em.createNativeQuery("UPDATE building_profile SET introduction = '새 소개', version = version + 1 WHERE building_node_id = :id")
                .setParameter("id", stale.getBuildingNodeId()).executeUpdate();
        stale.setIntroduction("이전 버전으로 덮기");

        assertThatThrownBy(() -> em.merge(stale)).isInstanceOf(OptimisticLockException.class);
    }

    @Test
    void optimisticVersionIncrementsForFacilityContentUpdates() {
        Facility facility = facilities.saveAndFlush(Facility.builder()
                .node(node("버전 검증", NodeType.POI)).category("CAFE").onCampus(true).build());
        FacilityProfile profile = facilityProfiles.saveAndFlush(facilityProfile(facility.getId(), "facility:version"));
        assertThat(profile.getVersion()).isZero();

        profile.setIntroduction("갱신한 소개");
        em.flush();
        em.clear();

        assertThat(facilityProfiles.findById(facility.getId()).orElseThrow().getVersion()).isEqualTo(1L);
    }

    private Node node(String name, NodeType type) {
        return nodes.saveAndFlush(Node.builder().name(name).lat(37.55).lng(126.92)
                .floor("L").floorOrder(1).nodeType(type).searchable(true).build());
    }

    private BuildingProfile buildingProfile(Long id, String code) {
        return BuildingProfile.builder().buildingNodeId(id).buildingCode(code).buildingName("공식 건물명")
                .sourceRecordKey("building:" + code).sourceUrl(SOURCE_URL).sourceVersion("2026-10-20")
                .importedAt(IMPORTED_AT).build();
    }

    private FacilityProfile facilityProfile(Long id, String sourceKey) {
        return FacilityProfile.builder().facilityId(id).sourceRecordKey(sourceKey)
                .sourceUrl(SOURCE_URL).sourceVersion("2026-10-20").importedAt(IMPORTED_AT).build();
    }
}
