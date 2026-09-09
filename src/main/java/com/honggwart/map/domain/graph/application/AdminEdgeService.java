package com.honggwart.map.domain.graph.application;

import java.util.LinkedHashMap;
import java.util.Map;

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
        if (id != null) edgeRepository.findById(id).filter(existing -> existing.getLayer() != null)
                .ifPresent(existing -> { throw new CustomException(ErrorCode.MANAGED_BY_LAYER); });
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
        edgeRepository.findById(edgeId).filter(existing -> existing.getLayer() != null)
                .ifPresent(existing -> { throw new CustomException(ErrorCode.MANAGED_BY_LAYER); });
        edgeRepository.deleteById(edgeId);
        eventPublisher.publishEvent(new GraphChangedEvent());
    }
}
