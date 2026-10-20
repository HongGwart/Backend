package com.honggwart.map.domain.facility.application;

import java.util.LinkedHashMap;
import java.util.Map;

import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.honggwart.map.domain.facility.dao.FacilityRepository;
import com.honggwart.map.domain.facility.domain.Facility;
import com.honggwart.map.domain.node.dao.NodeRepository;
import com.honggwart.map.domain.node.domain.Node;
import com.honggwart.map.domain.node.domain.event.NodePersistedEvent;
import com.honggwart.map.domain.place.application.PlaceCommands;
import com.honggwart.map.domain.placeinfo.dao.BuildingProfileRepository;
import com.honggwart.map.domain.placeinfo.dao.FacilityProfileRepository;
import com.honggwart.map.global.exception.CustomException;
import com.honggwart.map.global.exception.ErrorCode;

/**
 * 시설의 <b>쓰기 진입점</b>이자 색인 동기화 이벤트 발행 지점 (API.md §3).
 *
 * <p>시설이 바뀌면 도큐먼트의 {@code category}가 달라지므로 소유 노드에 대해
 * {@link NodePersistedEvent}를 발행한다. 그래프는 영향받지 않는다 — 시설은 간선을 갖지 않는다.
 */
@Service
public class AdminFacilityService {

    private final FacilityRepository facilityRepository;
    private final NodeRepository nodeRepository;
    private final ApplicationEventPublisher eventPublisher;
    private final BuildingProfileRepository buildingProfiles;
    private final FacilityProfileRepository facilityProfiles;
    private final PlaceCommands places;

    public AdminFacilityService(FacilityRepository facilityRepository,
                                NodeRepository nodeRepository,
                                ApplicationEventPublisher eventPublisher,
                                BuildingProfileRepository buildingProfiles,
                                FacilityProfileRepository facilityProfiles, PlaceCommands places) {
        this.facilityRepository = facilityRepository;
        this.nodeRepository = nodeRepository;
        this.eventPublisher = eventPublisher;
        this.buildingProfiles = buildingProfiles;
        this.facilityProfiles = facilityProfiles;
        this.places = places;
    }

    /** 시설 생성·수정. {@code nodeId}는 필수다 — 이름·좌표는 노드 쪽에서 설정한다(DATA_MODEL.md §2). */
    @Transactional
    public Facility saveFacility(Long id, long nodeId, String category, boolean onCampus,
                                 Map<String, Object> properties) {
        Node node = nodeRepository.findById(nodeId)
                .orElseThrow(() -> new CustomException(
                        ErrorCode.NODE_NOT_FOUND, "노드를 찾을 수 없습니다: " + nodeId));

        return saveFacility(Facility.builder()
                .id(id)
                .node(node)
                .category(category)
                .onCampus(onCampus)
                .properties(properties == null ? new LinkedHashMap<>() : properties)
                .build());
    }

    @Transactional
    public Facility saveFacility(Facility facility) {
        long nodeId = facility.getNode().getId();
        nodeRepository.findLockedById(nodeId).orElseThrow(() -> new CustomException(ErrorCode.NODE_NOT_FOUND));
        places.validateFacilityChange(facility.getId(), nodeId, facility.getCategory(),
                facility.isOnCampus(), facility.getProperties());
        if (buildingProfiles.existsById(nodeId))
            throw new CustomException(ErrorCode.PLACE_INFO_CONFLICT, "등록된 건물을 시설로 중복 분류할 수 없습니다.");
        facilityRepository.findByNodeId(nodeId).ifPresent(existing -> {
            if (!existing.getId().equals(facility.getId()))
                throw new CustomException(ErrorCode.PLACE_INFO_CONFLICT, "이 노드에는 이미 시설이 등록되어 있습니다.");
        });
        if (facility.getId() != null && facilityProfiles.existsById(facility.getId())) {
            facilityRepository.findById(facility.getId()).ifPresent(existing -> {
                if (!existing.getNode().getId().equals(nodeId))
                    throw new CustomException(ErrorCode.PLACE_INFO_CONFLICT,
                            "소개가 등록된 시설은 다른 노드로 재지정할 수 없습니다. 원본 매핑을 검수하세요.");
            });
        }
        Facility saved = facilityRepository.saveAndFlush(facility);
        places.facilitySaved(saved.getId());
        // 도큐먼트의 category가 달라진다.
        eventPublisher.publishEvent(new NodePersistedEvent(saved.getNode().getId()));
        return saved;
    }

    @Transactional
    public void deleteFacility(long facilityId) {
        facilityRepository.findById(facilityId).ifPresent(facility -> {
            long nodeId = facility.getNode().getId();
            nodeRepository.findLockedById(nodeId).orElseThrow(() -> new CustomException(ErrorCode.NODE_NOT_FOUND));
            places.beforeFacilityDelete(facilityId);
            facilityRepository.delete(facility);
            eventPublisher.publishEvent(new NodePersistedEvent(nodeId));
        });
    }
}
