package com.honggwart.map.helper;

import java.util.List;
import java.util.Map;

import com.honggwart.map.domain.graph.domain.EdgeType;
import com.honggwart.map.domain.node.domain.NodeType;
import com.honggwart.map.domain.routing.domain.graph.EdgeRef;
import com.honggwart.map.domain.routing.domain.graph.GraphNode;

/** 손으로 만든 그래프 — DB 없이 알고리즘만 검증할 때 쓴다. */
public final class GraphFixtures {

    private GraphFixtures() {
    }

    public static GraphNode node(long id, double lat, double lng, int floor) {
        return new GraphNode(id, lat, lng, floor, NodeType.WAYPOINT, null, null, null, Map.of());
    }

    public static GraphNode node(long id, double lat, double lng, int floor, NodeType type, String name) {
        return new GraphNode(id, lat, lng, floor, type, name, name, null, Map.of());
    }

    public static GraphNode child(long id, double lat, double lng, int floor,
                                  NodeType type, String name, Long parentId) {
        return new GraphNode(id, lat, lng, floor, type, name, name, parentId, Map.of());
    }

    public static EdgeRef edge(long edgeId, long from, long to, double weight, EdgeType type, boolean indoor) {
        return new EdgeRef(edgeId, from, to, weight, type, indoor, true, Map.of());
    }

    public static EdgeRef edge(long edgeId, long from, long to, double weight,
                               EdgeType type, boolean indoor, Map<String, Object> properties) {
        return new EdgeRef(edgeId, from, to, weight, type, indoor, true, properties);
    }

    public static EdgeRef oneWay(long edgeId, long from, long to, double weight, EdgeType type, boolean indoor) {
        return new EdgeRef(edgeId, from, to, weight, type, indoor, false, Map.of());
    }

    /**
     * 직선 실외 경로. 좌표는 정북 방향으로 일정하게 증가시켜 회전이 생기지 않게 한다.
     * 위도 37.55 부근에서 0.0001° ≈ 11.1m.
     */
    public static List<GraphNode> straightLineNorth(int count, double startLat, double lng, int floor) {
        return java.util.stream.IntStream.range(0, count)
                .mapToObj(i -> node(i + 1L, startLat + i * 0.0003, lng, floor))
                .toList();
    }
}
