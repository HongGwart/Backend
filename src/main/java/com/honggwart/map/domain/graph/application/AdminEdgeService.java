package com.honggwart.map.domain.graph.application;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.List;
import java.util.TreeSet;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import jakarta.persistence.LockModeType;

import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.honggwart.map.domain.graph.dao.EdgeRepository;
import com.honggwart.map.domain.graph.domain.Edge;
import com.honggwart.map.domain.graph.domain.EdgeType;
import com.honggwart.map.domain.node.dao.NodeRepository;
import com.honggwart.map.domain.node.domain.Node;
import com.honggwart.map.domain.routing.domain.event.GraphChangedEvent;
import com.honggwart.map.global.exception.CustomException;
import com.honggwart.map.global.exception.ErrorCode;

/**
 * 간선의 <b>쓰기 진입점</b>이자 그래프 동기화 이벤트 발행 지점 (API.md §3).
 *
 * <p>간선은 검색과 무관하다 — 색인 이벤트는 내지 않고 {@link GraphChangedEvent}만 발행한다.
 *
 * <p>양 끝 노드 존재 확인을 위해 {@link NodeRepository}를 읽는다. 도메인 경계를 넘는 참조지만
 * 간선은 노드 없이는 정의될 수 없으므로 불가피하다.
 */
@Service
public class AdminEdgeService {

    private final EdgeRepository edgeRepository;
    private final NodeRepository nodeRepository;
    private final ApplicationEventPublisher eventPublisher;
    @PersistenceContext private EntityManager entityManager;

    public AdminEdgeService(EdgeRepository edgeRepository,
                            NodeRepository nodeRepository,
                            ApplicationEventPublisher eventPublisher) {
        this.edgeRepository = edgeRepository;
        this.nodeRepository = nodeRepository;
        this.eventPublisher = eventPublisher;
    }

    /** 간선 생성·수정. {@code id}가 null이면 생성이다. */
    @Transactional
    public Edge saveEdge(Long id, long fromNodeId, long toNodeId, double weight,
                         EdgeType edgeType, boolean indoor, boolean bidirectional,
                         Map<String, Object> properties) {
        TreeSet<Long> endpointIds = new TreeSet<>(List.of(fromNodeId,toNodeId));
        if (id != null) edgeRepository.findById(id).ifPresent(old -> {
            endpointIds.add(old.getFromNode().getId()); endpointIds.add(old.getToNode().getId());
        });
        Map<Long,Node> locked = lockUnmanagedNodes(endpointIds);
        if (id != null) edgeRepository.findLockedById(id).ifPresent(existing -> {
            entityManager.refresh(existing,LockModeType.PESSIMISTIC_WRITE);
            if (existing.getLayer() != null || !endpointIds.contains(existing.getFromNode().getId())
                    || !endpointIds.contains(existing.getToNode().getId())) throw new CustomException(ErrorCode.MANAGED_BY_LAYER);
        });
        Node fromNode = locked.get(fromNodeId), toNode = locked.get(toNodeId);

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
        Edge initial = edgeRepository.findById(edgeId).orElse(null);
        if (initial == null) return;
        TreeSet<Long> endpointIds = new TreeSet<>(List.of(initial.getFromNode().getId(),initial.getToNode().getId()));
        lockUnmanagedNodes(endpointIds);
        Edge existing = edgeRepository.findLockedById(edgeId).orElse(null);
        if (existing == null) return;
        entityManager.refresh(existing,LockModeType.PESSIMISTIC_WRITE);
        if (existing.getLayer() != null || !endpointIds.contains(existing.getFromNode().getId())
                || !endpointIds.contains(existing.getToNode().getId())) throw new CustomException(ErrorCode.MANAGED_BY_LAYER);
        edgeRepository.deleteById(edgeId);
        eventPublisher.publishEvent(new GraphChangedEvent());
    }

    private Map<Long,Node> lockUnmanagedNodes(TreeSet<Long> ids) {
        Map<Long,Node> result = new LinkedHashMap<>();
        for (Long id : ids) {
            Node node = nodeRepository.findLockedById(id).orElseThrow(() -> new CustomException(ErrorCode.NODE_NOT_FOUND));
            entityManager.refresh(node,LockModeType.PESSIMISTIC_WRITE);
            if (node.getLayer() != null) throw new CustomException(ErrorCode.MANAGED_BY_LAYER);
            result.put(id,node);
        }
        return result;
    }
}
