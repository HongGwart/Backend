package com.honggwart.map.domain.routing.domain.graph;

import java.util.Map;

import com.honggwart.map.domain.graph.domain.EdgeType;

/**
 * 인접 리스트에 담기는 간선 참조. <b>진행 방향이 반영된</b> 값이다.
 *
 * <p>양방향 간선은 정방향 하나와 {@link #reversed()} 하나가 각각 출발 노드의 인접 리스트에
 * 들어간다. 둘은 {@link #edgeId}가 같다 — 물리적으로 같은 간선이므로 실내 여부·종류·도로명은
 * 방향과 무관하기 때문이다.
 */
public record EdgeRef(
        long edgeId,
        long fromNodeId,
        long toNodeId,
        double weight,
        EdgeType edgeType,
        boolean indoor,
        boolean bidirectional,
        Map<String, Object> properties,
        Long ownerLayerId,
        boolean sharedScope
) {
    public EdgeRef(long edgeId, long fromNodeId, long toNodeId, double weight, EdgeType edgeType,
                   boolean indoor, boolean bidirectional, Map<String, Object> properties) {
        this(edgeId, fromNodeId, toNodeId, weight, edgeType, indoor, bidirectional, properties, null, false);
    }

    /** 역방향 통행을 위한 뷰. edgeId는 그대로 유지한다. */
    public EdgeRef reversed() {
        return new EdgeRef(edgeId, toNodeId, fromNodeId, weight, edgeType, indoor, bidirectional,
                properties, ownerLayerId, sharedScope);
    }

    /** 응답에 표시할 보행 거리. 엘리베이터 시간·탐색 비용은 TravelTimePolicy가 별도로 계산한다. */
    public double walkingDistanceMeters() {
        return edgeType == EdgeType.ELEVATOR ? 0 : weight;
    }

    /** 층을 이동하는 간선인가. FLOOR_CHANGE step은 이 조건에서만 생성된다(V2__seed.sql §0-2). */
    public boolean isVerticalTransport() {
        return edgeType == EdgeType.STAIR || edgeType == EdgeType.ELEVATOR;
    }
}
