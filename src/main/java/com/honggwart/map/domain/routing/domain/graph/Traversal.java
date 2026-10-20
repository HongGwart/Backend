package com.honggwart.map.domain.routing.domain.graph;

import java.util.Objects;

import com.honggwart.map.domain.graph.domain.EdgeType;

/** 실제 진행 방향과 소속 건물을 반영한 간선 구간. 안내·시간·탐색이 같은 탑승 경계를 사용한다. */
public record Traversal(EdgeRef edge, GraphNode from, GraphNode to, GraphNode building, boolean shared) {
    public static Traversal of(GraphSnapshot graph, EdgeRef edge, long fromId, long toId) {
        GraphNode from = graph.node(fromId);
        GraphNode to = graph.node(toId);
        GraphNode fromBuilding = graph.symbolicAncestor(fromId);
        GraphNode toBuilding = graph.symbolicAncestor(toId);
        boolean shared = edge.sharedScope() || from.sharedLayerId() != null || to.sharedLayerId() != null
                || !Objects.equals(buildingId(fromBuilding), buildingId(toBuilding));
        return new Traversal(edge, from, to, shared ? null : fromBuilding, shared);
    }

    public Long visibleBuildingId() {
        return edge.indoor() ? buildingId(building) : null;
    }

    public int direction() {
        return shared || from.floor() == null || to.floor() == null
                ? 0 : Integer.compare(to.floorOrder(), from.floorOrder());
    }

    /** 같은 건물 엘리베이터는 층별 소유 레이어가 달라도 연속 탑승이다. */
    public boolean sameTransportRun(Traversal next) {
        return to.id() == next.from.id()
                && edge.isVerticalTransport() && next.edge.isVerticalTransport()
                && edge.edgeType() == next.edge.edgeType()
                && edge.indoor() == next.edge.indoor()
                && (Objects.equals(edge.ownerLayerId(), next.edge.ownerLayerId())
                    || edge.edgeType() == EdgeType.ELEVATOR && !shared && building != null)
                && shared == next.shared
                && Objects.equals(buildingId(building), buildingId(next.building))
                && direction() == next.direction();
    }

    private static Long buildingId(GraphNode building) {
        return building == null ? null : building.id();
    }
}
