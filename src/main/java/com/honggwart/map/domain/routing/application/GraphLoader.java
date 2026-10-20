package com.honggwart.map.domain.routing.application;

import java.util.List;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import com.honggwart.map.domain.graph.domain.Edge;
import com.honggwart.map.domain.graph.dao.EdgeRepository;
import com.honggwart.map.domain.layer.domain.LayerKind;
import com.honggwart.map.domain.layer.domain.MapLayer;
import com.honggwart.map.domain.node.domain.Node;
import com.honggwart.map.domain.node.dao.NodeRepository;
import com.honggwart.map.domain.node.domain.NodeType;
import com.honggwart.map.domain.place.application.PlaceCatalog;
import com.honggwart.map.domain.routing.domain.graph.EdgeRef;
import com.honggwart.map.domain.routing.domain.graph.GraphNode;
import com.honggwart.map.domain.routing.domain.graph.GraphSnapshot;

/**
 * DB → 인메모리 그래프 스냅샷 변환 (ROUTING.md §3).
 */
@Component
public class GraphLoader {

    private final NodeRepository nodeRepository;
    private final EdgeRepository edgeRepository;
    private final PlaceCatalog placeCatalog;
    private final boolean placesEnabled;

    public GraphLoader(NodeRepository nodeRepository, EdgeRepository edgeRepository) {
        this(nodeRepository, edgeRepository, null, false);
    }

    @Autowired
    public GraphLoader(NodeRepository nodeRepository, EdgeRepository edgeRepository,
                       PlaceCatalog placeCatalog, @Value("${app.places.enabled:false}") boolean placesEnabled) {
        this.nodeRepository = nodeRepository;
        this.edgeRepository = edgeRepository;
        this.placeCatalog = placeCatalog;
        this.placesEnabled = placesEnabled;
    }

    /**
     * 전체 그래프를 읽어 스냅샷을 만든다.
     *
     * <p>노드 조회에 <b>SYMBOLIC 제외 조건을 건다</b>(ROUTING.md §3의 명시적 요구).
     * {@link GraphSnapshot#of}도 같은 조건을 다시 적용하므로 방어가 이중이다 —
     * 이 불변식이 깨지면 그래프에 가짜 경로가 생기는데 증상이 "이상한 경로가 나온다" 정도라
     * 원인을 찾기 매우 어렵기 때문에 두 겹으로 막는다.
     */
    @Transactional(readOnly = true, propagation = Propagation.REQUIRES_NEW, isolation = Isolation.REPEATABLE_READ)
    public GraphSnapshot load() {
        // 통행 가능한 노드: SYMBOLIC 제외 조건을 쿼리에 건다(ROUTING.md §3의 명시적 요구).
        List<GraphNode> nodes = new java.util.ArrayList<>(
                nodeRepository.findAllTraversable().stream()
                        .map(GraphLoader::toGraphNode)
                        .toList());

        // SYMBOLIC은 별도로 읽어 <b>이름 해석용 메타데이터</b>로만 넘긴다.
        // step의 context.buildingName이 "가장 가까운 SYMBOLIC 조상의 이름"이라 이름은 필요하지만,
        // 통행 대상은 아니다. GraphSnapshot.of가 둘을 구분해 인접 리스트에서는 계속 배제한다.
        nodes.addAll(nodeRepository.findAllByNodeType(NodeType.SYMBOLIC).stream()
                .map(GraphLoader::toGraphNode)
                .toList());

        List<EdgeRef> edges = edgeRepository.findAllWithNodes().stream()
                .map(GraphLoader::toEdgeRef)
                .toList();
        return placesEnabled ? GraphSnapshot.of(nodes, edges, placeCatalog.all()) : GraphSnapshot.of(nodes, edges);
    }

    private static GraphNode toGraphNode(Node node) {
        Node parent = node.getParentNode();
        MapLayer layer = node.getLayer();
        boolean shared = layer != null && layer.getKind() == LayerKind.SHARED_PATHS;
        return new GraphNode(
                node.getId(),
                node.getLat(),
                node.getLng(),
                shared ? null : node.getFloor(),
                shared ? 0 : node.getFloorOrder(),
                node.getNodeType(),
                node.getName(),
                node.getDisplayName(),
                parent == null ? null : parent.getId(),
                node.getProperties(),
                shared ? layer.getId() : null);
    }

    private static EdgeRef toEdgeRef(Edge edge) {
        MapLayer layer = edge.getLayer();
        return new EdgeRef(
                edge.getId(),
                edge.getFromNode().getId(),
                edge.getToNode().getId(),
                edge.getWeight(),
                edge.getEdgeType(),
                edge.isIndoor(),
                edge.isBidirectional(),
                edge.getProperties(),
                layer == null ? null : layer.getId(),
                layer != null && layer.getKind() == LayerKind.SHARED_PATHS);
    }
}
