package com.honggwart.map.api;

import static org.hamcrest.Matchers.closeTo;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.io.InputStream;
import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import tools.jackson.databind.ObjectMapper;

import com.honggwart.map.domain.node.dao.NodeRepository;
import com.honggwart.map.domain.node.domain.Node;
import com.honggwart.map.domain.routing.api.RouteController;
import com.honggwart.map.domain.routing.application.GraphRegistry;
import com.honggwart.map.domain.routing.application.RouteService;
import com.honggwart.map.domain.routing.domain.graph.EdgeRef;
import com.honggwart.map.domain.routing.domain.graph.GraphNode;
import com.honggwart.map.domain.routing.domain.graph.GraphSnapshot;

/**
 * #19: 2026-10-08 개발 API의 R205→R504/R801 경로와 레이어 간선 조회에서 추출한 재현 그래프.
 * 경로에 필요한 양방향 간선만 포함한다. 외부 API나 DB 없이 실제 탐색→단계 생성→HTTP JSON을 검증한다.
 */
class ElevatorRouteApiTest {
    private MockMvc mvc;

    @BeforeEach
    void setUp() throws Exception {
        Fixture fixture;
        try (InputStream input = getClass().getResourceAsStream("/routing/r-building-elevator.json")) {
            fixture = new ObjectMapper().readValue(input, Fixture.class);
        }
        GraphRegistry registry = mock(GraphRegistry.class);
        when(registry.snapshot()).thenReturn(GraphSnapshot.of(fixture.nodes(), fixture.edges()));
        NodeRepository repository = mock(NodeRepository.class);
        for (GraphNode node : fixture.nodes()) {
            when(repository.findById(node.id())).thenReturn(Optional.of(Node.builder()
                    .id(node.id()).nodeType(node.nodeType()).build()));
        }
        mvc = MockMvcBuilders.standaloneSetup(new RouteController(new RouteService(registry, repository))).build();
    }

    @ParameterizedTest
    @CsvSource({"3968,5,9,37.361684537009,8,23", "4260,8,18,44.472245350233145,11,29"})
    void separatesElevatorAndLandingWalkInEveryMode(long destination, String floor, double vertical,
                                                    double walking, int landing, int end) throws Exception {
        var response = mvc.perform(get("/api/route")
                        .param("fromNodeId", "3678").param("toNodeId", Long.toString(destination)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.routes.length()").value(3));
        for (int i = 0; i < 3; i++) {
            String route = "$.routes[" + i + "]";
            response.andExpect(jsonPath(route + ".summary.floorChanges").value(1))
                    .andExpect(jsonPath(route + ".summary.distanceMeters").value(closeTo(13.684375040114368 + walking, 1e-8)))
                    .andExpect(jsonPath(route + ".summary.durationSeconds").value((int) Math.round((13.684375040114368 + vertical + walking) / 1.2)))
                    .andExpect(jsonPath(route + ".steps.length()").value(5))
                    .andExpect(jsonPath(route + ".steps[0].type").value("DEPART"))
                    .andExpect(jsonPath(route + ".steps[0].distanceMeters").value(0.0))
                    .andExpect(jsonPath(route + ".steps[0].durationSeconds").value(0))
                    .andExpect(jsonPath(route + ".steps[0].polylineRange[0]").value(0))
                    .andExpect(jsonPath(route + ".steps[0].polylineRange[1]").value(0))
                    .andExpect(jsonPath(route + ".steps[1].type").value("WALK"))
                    .andExpect(jsonPath(route + ".steps[1].instruction").value("경로를 따라 걸어가세요"))
                    .andExpect(jsonPath(route + ".steps[1].distanceMeters").value(closeTo(13.684375040114368, 1e-8)))
                    .andExpect(jsonPath(route + ".steps[1].polylineRange[0]").value(0))
                    .andExpect(jsonPath(route + ".steps[1].polylineRange[1]").value(5))
                    .andExpect(jsonPath(route + ".steps[2].type").value("FLOOR_CHANGE"))
                    .andExpect(jsonPath(route + ".steps[2].meta.fromFloor").value("2"))
                    .andExpect(jsonPath(route + ".steps[2].meta.toFloor").value(floor))
                    .andExpect(jsonPath(route + ".steps[2].meta.transport").value("ELEVATOR"))
                    .andExpect(jsonPath(route + ".steps[2].distanceMeters").value(0.0))
                    .andExpect(jsonPath(route + ".steps[2].durationSeconds").value((int) Math.round(vertical / 1.2)))
                    .andExpect(jsonPath(route + ".steps[2].polylineRange[0]").value(5))
                    .andExpect(jsonPath(route + ".steps[2].polylineRange[1]").value(landing))
                    .andExpect(jsonPath(route + ".steps[3].type").value("WALK"))
                    .andExpect(jsonPath(route + ".steps[3].instruction").value("엘리베이터에서 내려 이동하세요"))
                    .andExpect(jsonPath(route + ".steps[3].meta").doesNotExist())
                    .andExpect(jsonPath(route + ".steps[3].distanceMeters").value(closeTo(walking, 1e-8)))
                    .andExpect(jsonPath(route + ".steps[3].polylineRange[0]").value(landing))
                    .andExpect(jsonPath(route + ".steps[3].polylineRange[1]").value(end))
                    .andExpect(jsonPath(route + ".steps[3].context.floor").value(floor))
                    .andExpect(jsonPath(route + ".steps[3].context.buildingNodeId").value(3555))
                    .andExpect(jsonPath(route + ".steps[3].bearing").isNumber())
                    .andExpect(jsonPath(route + ".steps[4].type").value("ARRIVE"))
                    .andExpect(jsonPath(route + ".steps[4].distanceMeters").value(0.0))
                    .andExpect(jsonPath(route + ".steps[4].polylineRange[0]").value(end))
                    .andExpect(jsonPath(route + ".steps[4].polylineRange[1]").value(end));
        }
    }

    @ParameterizedTest
    @CsvSource({"3968,5,9,37.361684537009", "4260,8,18,44.472245350233145"})
    void downwardRideAlsoEndsAtTheLanding(long origin, String floor, double vertical, double approach) throws Exception {
        mvc.perform(get("/api/route").param("fromNodeId", Long.toString(origin))
                        .param("toNodeId", "3678").param("mode", "SHORTEST"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.routes[0].summary.distanceMeters").value(closeTo(approach + 13.684375040114368, 1e-8)))
                .andExpect(jsonPath("$.routes[0].summary.durationSeconds").value((int) Math.round((approach + vertical + 13.684375040114368) / 1.2)))
                .andExpect(jsonPath("$.routes[0].steps.length()").value(5))
                .andExpect(jsonPath("$.routes[0].steps[0].distanceMeters").value(0.0))
                .andExpect(jsonPath("$.routes[0].steps[1].type").value("WALK"))
                .andExpect(jsonPath("$.routes[0].steps[1].distanceMeters").value(closeTo(approach, 1e-8)))
                .andExpect(jsonPath("$.routes[0].steps[2].meta.fromFloor").value(floor))
                .andExpect(jsonPath("$.routes[0].steps[2].meta.toFloor").value("2"))
                .andExpect(jsonPath("$.routes[0].steps[2].instruction").value("엘리베이터로 2층까지 내려가세요"))
                .andExpect(jsonPath("$.routes[0].steps[2].distanceMeters").value(0.0))
                .andExpect(jsonPath("$.routes[0].steps[2].durationSeconds").value((int) Math.round(vertical / 1.2)))
                .andExpect(jsonPath("$.routes[0].steps[3].type").value("WALK"))
                .andExpect(jsonPath("$.routes[0].steps[3].context.floor").value("2"))
                .andExpect(jsonPath("$.routes[0].steps[3].distanceMeters").value(closeTo(13.684375040114368, 1e-8)));
    }

    @ParameterizedTest
    @CsvSource({"3689,3927,3,8", "3927,3689,3,8", "3689,4190,6,15", "4190,3689,6,15"})
    void elevatorOnlyRouteHasZeroDistanceButRetainsTravelTime(long origin, long destination,
                                                             int floors, int seconds) throws Exception {
        var response = mvc.perform(get("/api/route")
                        .param("fromNodeId", Long.toString(origin)).param("toNodeId", Long.toString(destination)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.routes.length()").value(3));
        for (int i = 0; i < 3; i++) {
            String route = "$.routes[" + i + "]";
            response.andExpect(jsonPath(route + ".summary.distanceMeters").value(0.0))
                    .andExpect(jsonPath(route + ".summary.durationSeconds").value(seconds))
                    .andExpect(jsonPath(route + ".summary.floorChanges").value(1))
                    .andExpect(jsonPath(route + ".steps.length()").value(3))
                    .andExpect(jsonPath(route + ".steps[0].type").value("DEPART"))
                    .andExpect(jsonPath(route + ".steps[1].type").value("FLOOR_CHANGE"))
                    .andExpect(jsonPath(route + ".steps[1].distanceMeters").value(0.0))
                    .andExpect(jsonPath(route + ".steps[1].durationSeconds").value(seconds))
                    .andExpect(jsonPath(route + ".steps[1].polylineRange[0]").value(0))
                    .andExpect(jsonPath(route + ".steps[1].polylineRange[1]").value(floors))
                    .andExpect(jsonPath(route + ".steps[2].type").value("ARRIVE"));
        }
    }

    record Fixture(List<GraphNode> nodes, List<EdgeRef> edges) {}
}
