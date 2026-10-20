package com.honggwart.map.domain.routing.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Set;

import org.junit.jupiter.api.Test;

import com.honggwart.map.domain.graph.dao.EdgeRepository;
import com.honggwart.map.domain.graph.domain.Edge;
import com.honggwart.map.domain.graph.domain.EdgeType;
import com.honggwart.map.domain.layer.domain.LayerKind;
import com.honggwart.map.domain.layer.domain.MapLayer;
import com.honggwart.map.domain.node.dao.NodeRepository;
import com.honggwart.map.domain.node.domain.Node;
import com.honggwart.map.domain.node.domain.NodeType;
import com.honggwart.map.domain.routing.domain.RouteResult;
import com.honggwart.map.domain.routing.domain.RoutingMode;
import com.honggwart.map.domain.routing.domain.graph.GraphSnapshot;

class SharedGraphLoaderTest {

    @Test
    void sharedOwnershipReachesGraphAndPublicPolylineWithoutFakeZeroFloor() {
        MapLayer sharedLayer = MapLayer.builder().id(90L).kind(LayerKind.SHARED_PATHS).build();
        Node from = Node.builder().id(1L).nodeType(NodeType.WAYPOINT).layer(sharedLayer)
                .floor(0).lat(37.55).lng(126.92).build();
        Node to = Node.builder().id(2L).nodeType(NodeType.WAYPOINT).layer(sharedLayer)
                .floor(0).lat(37.551).lng(126.92).build();
        Edge edge = Edge.builder().id(10L).fromNode(from).toNode(to).weight(20)
                .edgeType(EdgeType.STAIR).indoor(false).bidirectional(true).layer(sharedLayer).build();
        NodeRepository nodes = mock(NodeRepository.class);
        EdgeRepository edges = mock(EdgeRepository.class);
        when(nodes.findAllTraversable()).thenReturn(List.of(from, to));
        when(nodes.findAllByNodeType(NodeType.SYMBOLIC)).thenReturn(List.of());
        when(edges.findAllWithNodes()).thenReturn(List.of(edge));
        when(nodes.findById(1L)).thenReturn(java.util.Optional.of(from));
        when(nodes.findById(2L)).thenReturn(java.util.Optional.of(to));
        GraphLoader loader = new GraphLoader(nodes, edges);
        GraphRegistry registry = new GraphRegistry(loader);
        registry.reload();
        GraphSnapshot graph = registry.snapshot();

        assertThat(graph.node(1).sharedLayerId()).isEqualTo(90L);
        assertThat(graph.node(1).floor()).isNull();
        assertThat(graph.edge(10).ownerLayerId()).isEqualTo(90L);
        assertThat(graph.edge(10).sharedScope()).isTrue();
        assertThat(graph.neighbors(2).getFirst().sharedScope()).isTrue();

        RouteResult route = new RouteService(registry, nodes, java.time.Clock.systemDefaultZone())
                .route(1, 2, Set.of(RoutingMode.SHORTEST)).getFirst();
        assertThat(route.polyline()).allSatisfy(point -> {
            assertThat(point.floor()).isNull();
            assertThat(point.floorOrder()).isZero();
            assertThat(point.indoor()).isFalse();
        });
        assertThat(route.summary().features().stairs()).isEqualTo(1);
    }

    @Test
    void mixedDrawingUsesNodePhysicalFloorAndParentWhileKeepingReferenceIdentity() {
        Node g = Node.builder().id(100L).nodeType(NodeType.SYMBOLIC).name("G동").floor(0).build();
        Node h = Node.builder().id(200L).nodeType(NodeType.SYMBOLIC).name("H동").floor(0).build();
        MapLayer g4 = MapLayer.builder().id(80L).kind(LayerKind.FLOOR_PLAN)
                .buildingNode(g).floor("4").floorOrder(4).build();
        Node h1 = Node.builder().id(1L).nodeType(NodeType.ENTRANCE).layer(g4)
                .parentNode(h).floor(1).build();
        NodeRepository nodes = mock(NodeRepository.class);
        EdgeRepository edges = mock(EdgeRepository.class);
        when(nodes.findAllTraversable()).thenReturn(List.of(h1));
        when(nodes.findAllByNodeType(NodeType.SYMBOLIC)).thenReturn(List.of(g, h));
        when(edges.findAllWithNodes()).thenReturn(List.of());

        GraphSnapshot graph = new GraphLoader(nodes, edges).load();

        assertThat(graph.node(1).floor()).isEqualTo("1");
        assertThat(graph.node(1).floorOrder()).isEqualTo(1);
        assertThat(graph.symbolicAncestor(1).id()).isEqualTo(200);
        assertThat(graph.node(1).sharedLayerId()).isNull();
    }
}
