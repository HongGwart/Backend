package com.honggwart.map.api;

import static com.honggwart.map.helper.GraphFixtures.child;
import static com.honggwart.map.helper.GraphFixtures.edge;
import static com.honggwart.map.helper.GraphFixtures.node;
import static com.honggwart.map.helper.GraphFixtures.oneWay;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import com.honggwart.map.domain.graph.domain.EdgeType;
import com.honggwart.map.domain.node.dao.NodeRepository;
import com.honggwart.map.domain.node.domain.Node;
import com.honggwart.map.domain.node.domain.NodeType;
import com.honggwart.map.domain.routing.api.RouteController;
import com.honggwart.map.domain.routing.application.GraphRegistry;
import com.honggwart.map.domain.routing.application.RouteService;
import com.honggwart.map.domain.routing.domain.graph.GraphSnapshot;

class MajorPointRouteApiTest {

    @Test
    void routeViaTwoBuildingEntrancesKeepsFiveWalksWithDoorNamesAndOrderedTurns() throws Exception {
        var nodes = List.of(
                node(100, 37.55, 126.92, 0, NodeType.SYMBOLIC, "F동"),
                node(200, 37.55, 126.92, 0, NodeType.SYMBOLIC, "B동"),
                node(300, 37.55, 126.92, 0, NodeType.SYMBOLIC, "C동"),
                child(1, 37.5500, 126.9190, 3, NodeType.POI, "F301", 100L),
                child(2, 37.5500, 126.9200, 3, NodeType.ENTRANCE, "F3 남측 외부 출입구", 100L),
                child(3, 37.5501, 126.9202, 1, NodeType.ENTRANCE, "B1 북동측 출입구", 200L),
                child(4, 37.5501, 126.9212, 1, NodeType.ENTRANCE, "B1 남동측 출입구", 200L),
                node(5, 37.5502, 126.9212, 0), node(6, 37.5502, 126.9213, 0), node(7, 37.5501, 126.9213, 0),
                child(8, 37.5501, 126.9214, 3, NodeType.ENTRANCE, "C3 북측 외부 출입구", 300L),
                child(9, 37.5501, 126.9215, 3, NodeType.POI, "C319", 300L),
                node(20, 37.5503, 126.9212, 0), node(21, 37.5500, 126.9213, 0), node(22, 37.5503, 126.9213, 0));
        var edges = List.of(
                edge(11, 1, 2, 20, EdgeType.CORRIDOR, true), edge(12, 2, 3, 68, EdgeType.OUTDOOR_PATH, false),
                edge(13, 3, 4, 10, EdgeType.CORRIDOR, true), edge(14, 4, 5, 4, EdgeType.OUTDOOR_PATH, false),
                edge(15, 5, 6, 19, EdgeType.OUTDOOR_PATH, false), edge(16, 6, 7, 9, EdgeType.OUTDOOR_PATH, false),
                edge(17, 7, 8, 2, EdgeType.OUTDOOR_PATH, false), edge(18, 8, 9, 91, EdgeType.CORRIDOR, true),
                edge(19, 5, 20, 5, EdgeType.OUTDOOR_PATH, false), edge(20, 7, 21, 5, EdgeType.OUTDOOR_PATH, false),
                // 6번에서 꺾이지만 세 번째 간선은 진입 전용이어서 보행자가 선택할 길은 하나다.
                oneWay(21, 22, 6, 5, EdgeType.OUTDOOR_PATH, false));
        var registry = mock(GraphRegistry.class);
        when(registry.snapshot()).thenReturn(GraphSnapshot.of(nodes, edges));
        var repository = mock(NodeRepository.class);
        for (long id : List.of(1L, 9L)) {
            when(repository.findById(id)).thenReturn(Optional.of(Node.builder().id(id).nodeType(NodeType.POI).build()));
        }
        var mvc = MockMvcBuilders.standaloneSetup(new RouteController(new RouteService(registry, repository))).build();
        byte[] json = mvc.perform(get("/api/route").param("fromNodeId", "1").param("toNodeId", "9").param("mode", "SHORTEST"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray();
        JsonNode route = new ObjectMapper().readTree(json).at("/routes/0");
        List<JsonNode> steps = List.copyOf(route.path("steps").values());

        assertThat(route.at("/summary/distanceMeters").asDouble()).isEqualTo(223);
        assertThat(route.at("/summary/durationSeconds").asInt()).isEqualTo(186);
        assertThat(route.path("polyline").size()).isEqualTo(9);
        assertThat(steps).extracting(s -> s.path("type").asString()).containsExactly(
                "DEPART", "WALK", "EXIT_BUILDING", "WALK", "ENTER_BUILDING", "WALK",
                "EXIT_BUILDING", "WALK", "ENTER_BUILDING", "WALK", "ARRIVE");
        assertThat(steps).filteredOn(s -> s.path("type").asString().equals("WALK"))
                .extracting(s -> s.path("distanceMeters").asDouble()).containsExactly(20.0, 68.0, 10.0, 34.0, 91.0);
        assertThat(steps.getFirst().path("instruction").asString()).contains("F3 남측 외부 출입구").doesNotContain("F동 F3");
        assertThat(steps.get(2).path("instruction").asString()).contains("B1 북동측 출입구").doesNotContain("B동 B1");
        assertThat(steps.get(4).path("instruction").asString()).contains("남동측");
        assertThat(steps.get(6).path("instruction").asString()).contains("북측");
        String outdoorDetails = steps.get(7).path("instruction").asString();
        assertThat(outdoorDetails).containsSubsequence("4m", "우회전", "32m", "좌회전")
                .containsOnlyOnce("우회전").containsOnlyOnce("좌회전");
        assertThat(steps.getLast().path("instruction").asString()).contains("C319");
        assertThat(steps.get(7).properties()).extracting(Map.Entry::getKey).containsExactlyInAnyOrder(
                "type", "instruction", "lat", "lng", "bearing", "distanceMeters", "durationSeconds",
                "polylineRange", "context", "road", "landmark");
        assertThat(steps.get(7).path("polylineRange").values()).extracting(JsonNode::asInt).containsExactly(3, 7);
    }
}
