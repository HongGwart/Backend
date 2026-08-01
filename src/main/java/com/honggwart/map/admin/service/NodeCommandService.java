package com.honggwart.map.admin.service;

import java.util.LinkedHashMap;
import java.util.Map;

import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.honggwart.map.global.exception.CustomException;
import com.honggwart.map.global.exception.ErrorCode;
import com.honggwart.map.domain.facility.domain.Facility;
import com.honggwart.map.domain.facility.dao.FacilityRepository;
import com.honggwart.map.domain.graph.domain.Edge;
import com.honggwart.map.domain.graph.dao.EdgeRepository;
import com.honggwart.map.domain.graph.domain.EdgeType;
import com.honggwart.map.domain.node.domain.Node;
import com.honggwart.map.domain.node.domain.NodeAlias;
import com.honggwart.map.domain.node.dao.NodeAliasRepository;
import com.honggwart.map.domain.node.dao.NodeRepository;
import com.honggwart.map.domain.node.domain.NodeType;
import com.honggwart.map.domain.routing.domain.event.GraphChangedEvent;
import com.honggwart.map.domain.node.domain.event.NodeDeletedEvent;
import com.honggwart.map.domain.node.domain.event.NodePersistedEvent;

/**
 * 그래프·검색 데이터의 <b>쓰기 진입점</b>이자 동기화 이벤트 발행 지점 (API.md §3).
 *
 * <p>여기를 거치지 않고 리포지토리를 직접 쓰면 ES 색인과 인메모리 그래프가 갱신되지 않아
 * DB와 조용히 어긋난다. 두 파생 저장소(ES·GraphRegistry) 모두 트랜잭션을 따라 롤백되지
 * 않으므로, <b>이벤트는 커밋 후에만</b> 의미가 있고 발행 책임을 한곳에 모아둔다.
 *
 * <p>어떤 변경이 어떤 이벤트를 부르는지:
 * <ul>
 *   <li>Node — 이름·별칭·검색 여부가 바뀌므로 색인, 좌표·존재 여부가 바뀌므로 그래프 둘 다</li>
 *   <li>NodeAlias — 토큰이 달라지므로 색인만</li>
 *   <li>Facility — 도큐먼트의 category가 달라지므로 색인만</li>
 *   <li>Edge — 연결이 달라지므로 그래프만</li>
 * </ul>
 */
@Service
public class NodeCommandService {

    private final NodeRepository nodeRepository;
    private final NodeAliasRepository nodeAliasRepository;
    private final FacilityRepository facilityRepository;
    private final EdgeRepository edgeRepository;
    private final ApplicationEventPublisher eventPublisher;

    public NodeCommandService(NodeRepository nodeRepository,
                              NodeAliasRepository nodeAliasRepository,
                              FacilityRepository facilityRepository,
                              EdgeRepository edgeRepository,
                              ApplicationEventPublisher eventPublisher) {
        this.nodeRepository = nodeRepository;
        this.nodeAliasRepository = nodeAliasRepository;
        this.facilityRepository = facilityRepository;
        this.edgeRepository = edgeRepository;
        this.eventPublisher = eventPublisher;
    }

    // ── Node ────────────────────────────────────────────────────────────────

    @Transactional
    public Node saveNode(Node node) {
        Node saved = nodeRepository.save(node);
        eventPublisher.publishEvent(new NodePersistedEvent(saved.getId()));
        eventPublisher.publishEvent(new GraphChangedEvent());
        return saved;
    }

    /**
     * 노드 생성·수정. {@code id}가 null이면 생성이다.
     *
     * <p><b>수정은 전체 교체(PUT 의미)</b>다 — 요청에 없는 필드는 비워진다. 부분 수정이 필요하면
     * 별도 엔드포인트를 두어야 하며, 지금 형태로 부분 수정을 흉내 내면 "보낸 적 없는 값이
     * 남아 있는지"가 호출자마다 다르게 해석된다.
     */
    @Transactional
    public Node saveNode(Long id, String name, double lat, double lng, int floor,
                         Long parentNodeId, NodeType nodeType, boolean searchable,
                         String roomNumber, Map<String, Object> properties) {
        Node parent = parentNodeId == null ? null : nodeRepository.findById(parentNodeId)
                .orElseThrow(() -> new CustomException(
                        ErrorCode.NODE_NOT_FOUND, "노드를 찾을 수 없습니다: " + parentNodeId));

        Node node = Node.builder()
                .id(id)
                .name(name)
                .lat(lat).lng(lng).floor(floor)
                .parentNode(parent)
                .nodeType(nodeType)
                .searchable(searchable)
                .roomNumber(roomNumber)
                .properties(properties == null ? new LinkedHashMap<>() : properties)
                .build();
        return saveNode(node);
    }

    @Transactional
    public void deleteNode(long nodeId) {
        Node node = nodeRepository.findById(nodeId)
                .orElseThrow(() -> new CustomException(
                        ErrorCode.NODE_NOT_FOUND, "노드를 찾을 수 없습니다: " + nodeId));
        nodeRepository.delete(node);
        eventPublisher.publishEvent(new NodeDeletedEvent(nodeId));
        eventPublisher.publishEvent(new GraphChangedEvent());
    }

    // ── NodeAlias ───────────────────────────────────────────────────────────

    @Transactional
    public NodeAlias addAlias(long nodeId, String alias) {
        Node node = nodeRepository.findById(nodeId)
                .orElseThrow(() -> new CustomException(
                        ErrorCode.NODE_NOT_FOUND, "노드를 찾을 수 없습니다: " + nodeId));
        NodeAlias saved = nodeAliasRepository.save(
                NodeAlias.builder().node(node).alias(alias).build());
        // 별칭이 바뀌면 토큰이 달라지므로 색인만 갱신하면 된다.
        eventPublisher.publishEvent(new NodePersistedEvent(nodeId));
        return saved;
    }

    @Transactional
    public void removeAlias(long nodeId, long aliasId) {
        nodeAliasRepository.deleteById(aliasId);
        eventPublisher.publishEvent(new NodePersistedEvent(nodeId));
    }

    // ── Facility ────────────────────────────────────────────────────────────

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

    // ── Edge ────────────────────────────────────────────────────────────────

    /** 간선 생성·수정. {@code id}가 null이면 생성이다. */
    @Transactional
    public Edge saveEdge(Long id, long fromNodeId, long toNodeId, double weight,
                         EdgeType edgeType, boolean indoor, boolean bidirectional,
                         Map<String, Object> properties) {
        Node fromNode = nodeRepository.findById(fromNodeId)
                .orElseThrow(() -> new CustomException(
                        ErrorCode.NODE_NOT_FOUND, "노드를 찾을 수 없습니다: " + fromNodeId));
        Node toNode = nodeRepository.findById(toNodeId)
                .orElseThrow(() -> new CustomException(
                        ErrorCode.NODE_NOT_FOUND, "노드를 찾을 수 없습니다: " + toNodeId));

        return saveEdge(Edge.builder()
                .id(id)
                .fromNode(fromNode).toNode(toNode)
                .weight(weight).edgeType(edgeType)
                .indoor(indoor).bidirectional(bidirectional)
                .properties(properties == null ? new LinkedHashMap<>() : properties)
                .build());
    }

    @Transactional
    public Edge saveEdge(Edge edge) {
        Edge saved = edgeRepository.save(edge);
        // 간선은 검색과 무관하다 — 그래프만 다시 만든다.
        eventPublisher.publishEvent(new GraphChangedEvent());
        return saved;
    }

    @Transactional
    public void deleteEdge(long edgeId) {
        edgeRepository.deleteById(edgeId);
        eventPublisher.publishEvent(new GraphChangedEvent());
    }
}
