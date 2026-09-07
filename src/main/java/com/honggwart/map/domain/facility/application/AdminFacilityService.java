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

    public AdminFacilityService(FacilityRepository facilityRepository,
                                NodeRepository nodeRepository,
                                ApplicationEventPublisher eventPublisher) {
        this.facilityRepository = facilityRepository;
        this.nodeRepository = nodeRepository;
        this.eventPublisher = eventPublisher;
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
        Facility saved = facilityRepository.save(facility);
        // 도큐먼트의 category가 달라진다.
        eventPublisher.publishEvent(new NodePersistedEvent(saved.getNode().getId()));
        return saved;
    }

    @Transactional
    public void deleteFacility(long facilityId) {
        facilityRepository.findById(facilityId).ifPresent(facility -> {
            long nodeId = facility.getNode().getId();
            facilityRepository.delete(facility);
            eventPublisher.publishEvent(new NodePersistedEvent(nodeId));
        });
    }
}
