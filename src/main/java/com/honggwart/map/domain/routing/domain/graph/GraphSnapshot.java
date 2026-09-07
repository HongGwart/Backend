package com.honggwart.map.domain.routing.domain.graph;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.honggwart.map.domain.node.domain.NodeType;

/**
 * 불변 그래프 스냅샷 — 노드 맵 + 인접 리스트.
 *
 * <p>재빌드는 이 객체를 통째로 새로 만들어 교체하는 방식이다({@link GraphRegistry}). 그래야
 * 재빌드 도중에도 진행 중인 요청이 일관된 그래프를 계속 보게 된다 — 기존 스냅샷을 제자리에서
 * 수정하면 탐색 도중 간선이 사라지는 상황이 생긴다.
 */
public final class GraphSnapshot {

    /** 통행 가능한 노드만. Dijkstra가 보는 세계다. */
    private final Map<Long, GraphNode> traversable;

    /**
     * <b>SYMBOLIC 포함</b> 전체 노드의 메타데이터.
     *
     * <p>SYMBOLIC은 통행 대상이 아니지만 이름은 필요하다 — step의 {@code context.buildingName}이
     * "가장 가까운 SYMBOLIC 조상의 이름"이기 때문이다(ROUTING.md §5). 통행 가능성과 이름 조회를
     * 분리해, 상징 노드가 경로에 끼어들지 않으면서도 건물명은 해석되게 한다.
     */
    private final Map<Long, GraphNode> metadata;

    private final Map<Long, List<EdgeRef>> adjacency;
    private final Map<Long, EdgeRef> edgesById;

    private GraphSnapshot(Map<Long, GraphNode> traversable,
                          Map<Long, GraphNode> metadata,
                          Map<Long, List<EdgeRef>> adjacency,
                          Map<Long, EdgeRef> edgesById) {
        this.traversable = traversable;
        this.metadata = metadata;
        this.adjacency = adjacency;
        this.edgesById = edgesById;
    }

    public static GraphSnapshot empty() {
        return new GraphSnapshot(Map.of(), Map.of(), Map.of(), Map.of());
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
        Map<Long, GraphNode> metadata = new HashMap<>();
        Map<Long, GraphNode> traversable = new HashMap<>();
        for (GraphNode node : allNodes) {
            metadata.put(node.id(), node);
            if (node.nodeType() != NodeType.SYMBOLIC) {
                traversable.put(node.id(), node);
            }
        }

        Map<Long, List<EdgeRef>> adjacency = new HashMap<>();
        Map<Long, EdgeRef> edgesById = new HashMap<>();
        for (EdgeRef edge : allEdges) {
            if (!traversable.containsKey(edge.fromNodeId()) || !traversable.containsKey(edge.toNodeId())) {
                continue;
            }
            edgesById.put(edge.edgeId(), edge);
            adjacency.computeIfAbsent(edge.fromNodeId(), key -> new ArrayList<>()).add(edge);
            if (edge.bidirectional()) {
                adjacency.computeIfAbsent(edge.toNodeId(), key -> new ArrayList<>()).add(edge.reversed());
            }
        }

        adjacency.replaceAll((key, edges) -> List.copyOf(edges));
        return new GraphSnapshot(Map.copyOf(traversable), Map.copyOf(metadata),
                Map.copyOf(adjacency), Map.copyOf(edgesById));
    }

    /** 해당 노드에서 나가는 간선들(진행 방향 반영). 없으면 빈 목록. */
    public List<EdgeRef> neighbors(long nodeId) {
        return adjacency.getOrDefault(nodeId, List.of());
    }

    /** 노드 메타데이터. SYMBOLIC도 조회된다(이름 해석용) — 통행 가능 여부는 {@link #contains}로 본다. */
    public GraphNode node(long nodeId) {
        return metadata.get(nodeId);
    }

    public EdgeRef edge(long edgeId) {
        return edgesById.get(edgeId);
    }

    /** <b>통행 가능한가.</b> SYMBOLIC은 메타데이터로는 조회되지만 여기서는 false다. */
    public boolean contains(long nodeId) {
        return traversable.containsKey(nodeId);
    }

    /**
     * 가장 가까운 SYMBOLIC 조상(= 소속 건물). 없으면 null (ROUTING.md §5 {@code context}).
     *
     * <p>{@code parent_node_id}를 거슬러 올라간다. 자기 자신이 SYMBOLIC이면 자기 자신이다.
     */
    public GraphNode symbolicAncestor(long nodeId) {
        GraphNode current = metadata.get(nodeId);
        // 부모 체인에 순환이 생겨도 무한 루프에 빠지지 않도록 방문 노드를 기록한다.
        Set<Long> visited = new java.util.HashSet<>();
        while (current != null && visited.add(current.id())) {
            if (current.nodeType() == NodeType.SYMBOLIC) {
                return current;
            }
            Long parentId = current.parentNodeId();
            current = parentId == null ? null : metadata.get(parentId);
        }
        return null;
    }

    public Set<Long> nodeIds() {
        return traversable.keySet();
    }

    public int nodeCount() {
        return traversable.size();
    }

    public int edgeCount() {
        return edgesById.size();
    }
}
