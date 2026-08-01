package com.honggwart.map.routing.graph;

import java.util.List;

import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import com.honggwart.map.domain.graph.Edge;
import com.honggwart.map.domain.graph.EdgeRepository;
import com.honggwart.map.domain.node.Node;
import com.honggwart.map.domain.node.NodeRepository;

/**
 * DB → 인메모리 그래프 스냅샷 변환 (ROUTING.md §3).
 */
@Component
public class GraphLoader {

    private final NodeRepository nodeRepository;
    private final EdgeRepository edgeRepository;

    public GraphLoader(NodeRepository nodeRepository, EdgeRepository edgeRepository) {
        this.nodeRepository = nodeRepository;
        this.edgeRepository = edgeRepository;
    }

    /**
     * 전체 그래프를 읽어 스냅샷을 만든다.
     *
     * <p>노드 조회에 <b>SYMBOLIC 제외 조건을 건다</b>(ROUTING.md §3의 명시적 요구).
     * {@link GraphSnapshot#of}도 같은 조건을 다시 적용하므로 방어가 이중이다 —
     * 이 불변식이 깨지면 그래프에 가짜 경로가 생기는데 증상이 "이상한 경로가 나온다" 정도라
     * 원인을 찾기 매우 어렵기 때문에 두 겹으로 막는다.
     */
    @Transactional(readOnly = true)
    public GraphSnapshot load() {
        List<GraphNode> nodes = nodeRepository.findAllTraversable().stream()
                .map(GraphLoader::toGraphNode)
                .toList();
        List<EdgeRef> edges = edgeRepository.findAllWithNodes().stream()
                .map(GraphLoader::toEdgeRef)
                .toList();
        return GraphSnapshot.of(nodes, edges);
    }

    private static GraphNode toGraphNode(Node node) {
        Node parent = node.getParentNode();
        return new GraphNode(
                node.getId(),
                node.getLat(),
                node.getLng(),
                node.getFloor(),
                node.getNodeType(),
                node.getName(),
                node.getDisplayName(),
                parent == null ? null : parent.getId(),
                node.getProperties());
    }

    private static EdgeRef toEdgeRef(Edge edge) {
        return new EdgeRef(
                edge.getId(),
                edge.getFromNode().getId(),
                edge.getToNode().getId(),
                edge.getWeight(),
                edge.getEdgeType(),
                edge.isIndoor(),
                edge.isBidirectional(),
                edge.getProperties());
    }
}
