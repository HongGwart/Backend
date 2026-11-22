package com.honggwart.map.api;

import static com.honggwart.map.helper.GraphFixtures.edge;
import static com.honggwart.map.helper.GraphFixtures.node;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import com.honggwart.map.domain.graph.domain.EdgeType;
import com.honggwart.map.domain.node.dao.NodeRepository;
import com.honggwart.map.domain.node.domain.Node;
import com.honggwart.map.domain.routing.api.RouteController;
import com.honggwart.map.domain.routing.application.GraphRegistry;
import com.honggwart.map.domain.routing.application.RouteService;
import com.honggwart.map.domain.routing.domain.graph.EdgeRef;
import com.honggwart.map.domain.routing.domain.graph.GraphNode;
import com.honggwart.map.domain.routing.domain.graph.GraphSnapshot;

class StairRouteApiTest {
    @ParameterizedTest
    @CsvSource({"2,3,16,false", "3,2,16,false", "2,4,32,false", "4,2,32,false",
            "2,4,32,true", "4,2,32,true"})
    void stairTimeUsesFloorsWhileWalkingDistanceIsPreserved(int fromFloor, int toFloor,
                                                           int seconds, boolean split) throws Exception {
        var nodes = List.of(node(1, 37.55, 126.92, fromFloor), node(2, 37.551, 126.92, fromFloor),
                node(3, 37.551, 126.92, 3), node(4, 37.551, 126.92, toFloor),
                node(5, 37.552, 126.92, toFloor));
        List<EdgeRef> edges = new ArrayList<>(List.of(edge(11, 1, 2, 12, EdgeType.CORRIDOR, true),
                edge(14, 4, 5, 24, EdgeType.CORRIDOR, true)));
        if (split) {
            edges.add(edge(12, 2, 3, 10, EdgeType.STAIR, true));
            edges.add(edge(13, 3, 4, 10, EdgeType.STAIR, true));
        } else {
            edges.add(edge(12, 2, 4, 20, EdgeType.STAIR, true));
        }
        var response = routeApi(nodes, edges).perform(get("/api/route").param("fromNodeId", "1").param("toNodeId", "5"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.routes.length()").value(3));
        for (int i = 0; i < 3; i++) {
            String route = "$.routes[" + i + "]";
            response.andExpect(jsonPath(route + ".summary.distanceMeters").value(56.0))
                    .andExpect(jsonPath(route + ".summary.durationSeconds").value(seconds + 30))
                    .andExpect(jsonPath(route + ".summary.indoorPercent").value(100))
                    .andExpect(jsonPath(route + ".summary.elevatorCongested").value(false))
                    .andExpect(jsonPath(route + ".summary.floorChanges").value(1))
                    .andExpect(jsonPath(route + ".steps.length()").value(5))
                    .andExpect(jsonPath(route + ".steps[1].durationSeconds").value(10))
                    .andExpect(jsonPath(route + ".steps[2].type").value("FLOOR_CHANGE"))
                    .andExpect(jsonPath(route + ".steps[2].meta.transport").value("STAIR"))
                    .andExpect(jsonPath(route + ".steps[2].meta.congested").doesNotExist())
                    .andExpect(jsonPath(route + ".steps[2].meta.fromFloor").value(Integer.toString(fromFloor)))
                    .andExpect(jsonPath(route + ".steps[2].meta.toFloor").value(Integer.toString(toFloor)))
                    .andExpect(jsonPath(route + ".steps[2].distanceMeters").value(20.0))
                    .andExpect(jsonPath(route + ".steps[2].durationSeconds").value(seconds))
                    .andExpect(jsonPath(route + ".steps[2].polylineRange[0]").value(1))
                    .andExpect(jsonPath(route + ".steps[2].polylineRange[1]").value(split ? 3 : 2))
                    .andExpect(jsonPath(route + ".steps[3].durationSeconds").value(20));
        }
    }

    @ParameterizedTest
    @CsvSource({"STAIR,15", "OUTDOOR_PATH,10"})
    void sameFloorOutdoorTravelTimeReflectsEdgeTypeInEveryMode(EdgeType type, int seconds) throws Exception {
        var nodes = List.of(node(1, 37.55, 126.92, 1), node(2, 37.5501, 126.92, 1));
        var edges = List.of(edge(11, 1, 2, 12, type, false));
        var response = routeApi(nodes, edges).perform(get("/api/route").param("fromNodeId", "1").param("toNodeId", "2"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.routes.length()").value(3));
        for (int i = 0; i < 3; i++) {
            String route = "$.routes[" + i + "]";
            response.andExpect(jsonPath(route + ".summary.distanceMeters").value(12.0))
                    .andExpect(jsonPath(route + ".summary.durationSeconds").value(seconds))
                    .andExpect(jsonPath(route + ".steps[1].distanceMeters").value(12.0))
                    .andExpect(jsonPath(route + ".steps[1].durationSeconds").value(seconds));
        }
    }

    private static MockMvc routeApi(List<GraphNode> nodes, List<EdgeRef> edges) {
        GraphRegistry registry = mock(GraphRegistry.class);
        when(registry.snapshot()).thenReturn(GraphSnapshot.of(nodes, edges));
        NodeRepository repository = mock(NodeRepository.class);
        for (var node : nodes) {
            when(repository.findById(node.id())).thenReturn(Optional.of(Node.builder()
                    .id(node.id()).nodeType(node.nodeType()).build()));
        }
        return MockMvcBuilders.standaloneSetup(new RouteController(new RouteService(registry, repository))).build();
    }
}
