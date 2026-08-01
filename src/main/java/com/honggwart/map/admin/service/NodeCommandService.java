package com.honggwart.map.admin.service;

import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.honggwart.map.common.exception.NodeNotFoundException;
import com.honggwart.map.domain.facility.Facility;
import com.honggwart.map.domain.facility.FacilityRepository;
import com.honggwart.map.domain.graph.Edge;
import com.honggwart.map.domain.graph.EdgeRepository;
import com.honggwart.map.domain.node.Node;
import com.honggwart.map.domain.node.NodeAlias;
import com.honggwart.map.domain.node.NodeAliasRepository;
import com.honggwart.map.domain.node.NodeRepository;
import com.honggwart.map.routing.graph.GraphChangedEvent;
import com.honggwart.map.search.indexer.NodeDeletedEvent;
import com.honggwart.map.search.indexer.NodePersistedEvent;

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

    @Transactional
    public void deleteNode(long nodeId) {
        Node node = nodeRepository.findById(nodeId)
                .orElseThrow(() -> new NodeNotFoundException(nodeId));
        nodeRepository.delete(node);
        eventPublisher.publishEvent(new NodeDeletedEvent(nodeId));
        eventPublisher.publishEvent(new GraphChangedEvent());
    }

    // ── NodeAlias ───────────────────────────────────────────────────────────

    @Transactional
    public NodeAlias addAlias(long nodeId, String alias) {
        Node node = nodeRepository.findById(nodeId)
                .orElseThrow(() -> new NodeNotFoundException(nodeId));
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
