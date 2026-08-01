package com.honggwart.map.routing.graph;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.honggwart.map.domain.node.NodeType;

/**
 * 불변 그래프 스냅샷 — 노드 맵 + 인접 리스트.
 *
 * <p>재빌드는 이 객체를 통째로 새로 만들어 교체하는 방식이다({@link GraphRegistry}). 그래야
 * 재빌드 도중에도 진행 중인 요청이 일관된 그래프를 계속 보게 된다 — 기존 스냅샷을 제자리에서
 * 수정하면 탐색 도중 간선이 사라지는 상황이 생긴다.
 */
public final class GraphSnapshot {

    private final Map<Long, GraphNode> nodes;
    private final Map<Long, List<EdgeRef>> adjacency;
    private final Map<Long, EdgeRef> edgesById;

    private GraphSnapshot(Map<Long, GraphNode> nodes,
                          Map<Long, List<EdgeRef>> adjacency,
                          Map<Long, EdgeRef> edgesById) {
        this.nodes = nodes;
        this.adjacency = adjacency;
        this.edgesById = edgesById;
    }

    public static GraphSnapshot empty() {
        return new GraphSnapshot(Map.of(), Map.of(), Map.of());
    }

    /**
     * 노드·간선 목록으로 스냅샷을 만든다.
     *
     * <p>두 가지를 <b>구조적으로</b> 보장한다.
     * <ul>
     *   <li>{@code SYMBOLIC} 노드는 적재하지 않는다. 적재하면 정문 → 건물 → 후문처럼 상징 노드를
     *       관통하는 0비용 가짜 경로가 생긴다(ROUTING.md §3).</li>
     *   <li>양 끝 중 하나라도 적재되지 않은 간선은 버린다. 위 규칙 때문에 SYMBOLIC에 붙은 간선이
     *       흘러들어와도 여기서 걸러지므로, 관리자 API가 실수로 그런 간선을 만들어도
     *       그래프는 오염되지 않는다.</li>
     * </ul>
     */
    public static GraphSnapshot of(Collection<GraphNode> allNodes, Collection<EdgeRef> allEdges) {
        Map<Long, GraphNode> nodeMap = new HashMap<>();
        for (GraphNode node : allNodes) {
            if (node.nodeType() != NodeType.SYMBOLIC) {
                nodeMap.put(node.id(), node);
            }
        }

        Map<Long, List<EdgeRef>> adjacency = new HashMap<>();
        Map<Long, EdgeRef> edgesById = new HashMap<>();
        for (EdgeRef edge : allEdges) {
            if (!nodeMap.containsKey(edge.fromNodeId()) || !nodeMap.containsKey(edge.toNodeId())) {
                continue;
            }
            edgesById.put(edge.edgeId(), edge);
            adjacency.computeIfAbsent(edge.fromNodeId(), key -> new ArrayList<>()).add(edge);
            if (edge.bidirectional()) {
                adjacency.computeIfAbsent(edge.toNodeId(), key -> new ArrayList<>()).add(edge.reversed());
            }
        }

        adjacency.replaceAll((key, edges) -> List.copyOf(edges));
        return new GraphSnapshot(Map.copyOf(nodeMap), Map.copyOf(adjacency), Map.copyOf(edgesById));
    }

    /** 해당 노드에서 나가는 간선들(진행 방향 반영). 없으면 빈 목록. */
    public List<EdgeRef> neighbors(long nodeId) {
        return adjacency.getOrDefault(nodeId, List.of());
    }

    public GraphNode node(long nodeId) {
        return nodes.get(nodeId);
    }

    public EdgeRef edge(long edgeId) {
        return edgesById.get(edgeId);
    }

    public boolean contains(long nodeId) {
        return nodes.containsKey(nodeId);
    }

    public Set<Long> nodeIds() {
        return nodes.keySet();
    }

    public int nodeCount() {
        return nodes.size();
    }

    public int edgeCount() {
        return edgesById.size();
    }
}
