package com.honggwart.map.domain.routing.application;

import static com.honggwart.map.helper.GraphFixtures.child;
import static com.honggwart.map.helper.GraphFixtures.edge;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.hamcrest.Matchers.nullValue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import com.honggwart.map.domain.graph.domain.EdgeType;
import com.honggwart.map.domain.node.dao.NodeRepository;
import com.honggwart.map.domain.node.domain.NodeType;
import com.honggwart.map.domain.place.domain.PlaceMember;
import com.honggwart.map.domain.place.domain.PlaceView;
import com.honggwart.map.domain.routing.api.RouteController;
import com.honggwart.map.domain.routing.domain.EndpointReference;
import com.honggwart.map.domain.routing.domain.RouteQueryResult;
import com.honggwart.map.domain.routing.domain.RoutingMode;
import com.honggwart.map.domain.routing.domain.graph.EdgeRef;
import com.honggwart.map.domain.routing.domain.graph.GraphNode;
import com.honggwart.map.domain.routing.domain.graph.GraphSnapshot;
import com.honggwart.map.global.exception.GlobalExceptionHandler;

class PlaceRoutingTest {
    private final UUID buildingA = uuid(1), buildingB = uuid(2), emptyBuilding = uuid(3);
    private final UUID roomA = uuid(31), roomB = uuid(41), otherRoom = uuid(33), archived = uuid(51);
    private NodeRepository repository;
    private GraphRegistry registry;
    private RouteService service;
    private MockMvc mvc;
    private List<GraphNode> nodes;
    private List<EdgeRef> edges;
    private List<PlaceView> places;

    @BeforeEach
    void setUp() {
        nodes = List.of(
                node(1, NodeType.SYMBOLIC, null), node(2, NodeType.SYMBOLIC, null),
                node(3, NodeType.SYMBOLIC, null), node(4, NodeType.SYMBOLIC, null),
                node(11, NodeType.ENTRANCE, 1L), node(12, NodeType.ENTRANCE, 1L),
                node(21, NodeType.ENTRANCE, 2L), node(22, NodeType.ENTRANCE, 2L),
                node(31, NodeType.POI, 1L), node(32, NodeType.POI, 1L),
                node(33, NodeType.POI, 1L), node(41, NodeType.POI, 2L),
                node(42, NodeType.POI, 2L), node(51, NodeType.POI, 1L),
                node(61, NodeType.POI, 4L), node(100, NodeType.WAYPOINT, null),
                child(101, 37.55, 126.92, 1, NodeType.VERTICAL_LINK, "1층 승강기", 1L),
                child(102, 37.55, 126.92, 2, NodeType.VERTICAL_LINK, "2층 승강기", 1L));
        edges = List.of(
                edge(1, 11, 21, 30, EdgeType.OUTDOOR_PATH, false),
                edge(2, 12, 22, 40, EdgeType.CORRIDOR, true),
                edge(3, 31, 41, 10, EdgeType.OUTDOOR_PATH, false),
                edge(4, 32, 42, 20, EdgeType.CORRIDOR, true),
                edge(5, 61, 41, 1, EdgeType.OUTDOOR_PATH, false),
                edge(6, 101, 102, 3, EdgeType.ELEVATOR, true));
        places = List.of(
                place(buildingA, "BUILDING", null, 1L, "ACTIVE",
                        member(1, "BUILDING_ANCHOR"), member(11, "BUILDING_ENTRANCE"), member(12, "BUILDING_ENTRANCE")),
                place(buildingB, "BUILDING", null, 2L, "ACTIVE",
                        member(2, "BUILDING_ANCHOR"), member(21, "BUILDING_ENTRANCE"), member(22, "BUILDING_ENTRANCE")),
                place(emptyBuilding, "BUILDING", null, 3L, "ACTIVE", member(3, "BUILDING_ANCHOR")),
                place(roomA, "ROOM", buildingA, 31L, "ACTIVE", member(31, "ROOM_DOOR"), member(32, "ROOM_DOOR")),
                place(roomB, "ROOM", buildingB, 41L, "ACTIVE", member(41, "ROOM_DOOR"), member(42, "ROOM_DOOR")),
                place(otherRoom, "ROOM", buildingA, 33L, "ACTIVE", member(33, "ROOM_DOOR")),
                place(archived, "ROOM", buildingA, 51L, "ARCHIVED", member(51, "ROOM_DOOR")));
        repository = mock(NodeRepository.class);
        registry = mock(GraphRegistry.class);
        when(registry.snapshot()).thenReturn(GraphSnapshot.of(nodes, edges, places));
        service = new RouteService(registry, repository, true,
                Clock.fixed(Instant.parse("2026-10-05T00:55:00Z"), ZoneOffset.UTC));
        mvc = MockMvcBuilders.standaloneSetup(new RouteController(service))
                .setControllerAdvice(new GlobalExceptionHandler()).build();
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "SHORTEST", "INDOOR_PREFERRED", "STAIR_AVOIDANCE"})
    void distinctDoorsOfSameRoomReturnNoCandidatesInEveryMode(String mode) throws Exception {
        MockHttpServletRequestBuilder request = nodes(31, 32);
        if (!mode.isEmpty()) request.param("mode", mode);
        mvc.perform(request).andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("SAME_PLACE"))
                .andExpect(jsonPath("$.summary.distanceMeters").value(0.0))
                .andExpect(jsonPath("$.summary.durationSeconds").value(0))
                .andExpect(jsonPath("$.summary.indoorPercent").doesNotExist())
                .andExpect(jsonPath("$.summary.elevatorCongested").doesNotExist())
                .andExpect(jsonPath("$.routes").isEmpty())
                .andExpect(jsonPath("$.polyline").doesNotExist())
                .andExpect(jsonPath("$.steps").doesNotExist())
                .andExpect(jsonPath("$.bound").doesNotExist());
        verifyNoInteractions(repository);
    }

    @Test
    void samePlaceWorksWithoutAccessAndForMixedIdentifiers() throws Exception {
        mvc.perform(get("/api/route").param("fromPlaceId", emptyBuilding.toString()).param("toNodeId", "3"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.routes").isEmpty());
        mvc.perform(nodes(100, 100)).andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("SAME_PLACE"));
        mvc.perform(get("/api/route").param("fromPlaceId", roomA.toString()).param("toNodeId", "32"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("SAME_PLACE"));
    }

    @Test
    void choosesBothDoorsIndependentlyForEachModeAndRetainsRequestedIds() throws Exception {
        mvc.perform(nodes(31, 41)).andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("ROUTES_FOUND"))
                .andExpect(jsonPath("$.summary").value(nullValue()))
                .andExpect(jsonPath("$.routes.length()").value(3))
                .andExpect(jsonPath("$.routes[0].from.usedNodeId").value(31))
                .andExpect(jsonPath("$.routes[0].to.usedNodeId").value(41))
                .andExpect(jsonPath("$.routes[0].summary.indoorPercent").value(0))
                .andExpect(jsonPath("$.routes[0].summary.elevatorCongested").value(false))
                .andExpect(jsonPath("$.routes[1].from.nodeId").value(31))
                .andExpect(jsonPath("$.routes[1].from.placeId").value(roomA.toString()))
                .andExpect(jsonPath("$.routes[1].from.usedNodeId").value(32))
                .andExpect(jsonPath("$.routes[1].to.usedNodeId").value(42))
                .andExpect(jsonPath("$.routes[1].summary.indoorPercent").value(100))
                .andExpect(jsonPath("$.routes[1].summary.elevatorCongested").value(false))
                .andExpect(jsonPath("$.routes[2].from.usedNodeId").value(31))
                .andExpect(jsonPath("$.routes[2].to.usedNodeId").value(41))
                .andExpect(jsonPath("$.routes[2].summary.indoorPercent").value(0))
                .andExpect(jsonPath("$.routes[1].from.multiEntrance").value(true))
                .andExpect(jsonPath("$.routes[1].from.entranceName").value("node-32"));
        verifyNoInteractions(repository);
    }

    @Test
    void placeOnlyRequestsUseNullableNodeIdAndStableDisplayPoint() throws Exception {
        mvc.perform(get("/api/route").param("fromPlaceId", roomA.toString()).param("toPlaceId", roomB.toString())
                        .param("mode", "INDOOR_PREFERRED"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.routes.length()").value(1))
                .andExpect(jsonPath("$.routes[0].from.nodeId").value(nullValue()))
                .andExpect(jsonPath("$.routes[0].from.placeId").value(roomA.toString()))
                .andExpect(jsonPath("$.routes[0].from.lat").value(nodes.stream().filter(n -> n.id() == 31).findFirst().orElseThrow().lat()))
                .andExpect(jsonPath("$.routes[0].from.usedNodeId").value(32));
    }

    @Test
    void buildingsExcludeRoomDoorsAndDoNotInventAnchorCoordinates() throws Exception {
        mvc.perform(nodes(1, 2)).andExpect(status().isOk())
                .andExpect(jsonPath("$.routes[0].summary.distanceMeters").value(30.0))
                .andExpect(jsonPath("$.routes[0].from.usedNodeId").value(11))
                .andExpect(jsonPath("$.routes[0].to.usedNodeId").value(21))
                .andExpect(jsonPath("$.routes[0].from.lat").value(nullValue()))
                .andExpect(jsonPath("$.routes[1].from.usedNodeId").value(12))
                .andExpect(jsonPath("$.routes[1].to.usedNodeId").value(22));
        mvc.perform(nodes(3, 41)).andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error.code").value("ROUTE_NOT_FOUND"));
        mvc.perform(nodes(4, 41)).andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error.code").value("ROUTE_NOT_FOUND"));
    }

    @Test
    void zeroWalkingDistanceElevatorIsStillARealRouteInAllModes() throws Exception {
        var response = mvc.perform(nodes(101, 102)).andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("ROUTES_FOUND"))
                .andExpect(jsonPath("$.routes.length()").value(3));
        for (int index = 0; index < 3; index++) {
            response.andExpect(jsonPath("$.routes[" + index + "].summary.distanceMeters").value(0.0))
                    .andExpect(jsonPath("$.routes[" + index + "].summary.durationSeconds").value(44))
                    .andExpect(jsonPath("$.routes[" + index + "].summary.indoorPercent").value(0))
                    .andExpect(jsonPath("$.routes[" + index + "].summary.elevatorCongested").value(true))
                    .andExpect(jsonPath("$.routes[" + index + "].steps[1].type").value("FLOOR_CHANGE"))
                    .andExpect(jsonPath("$.routes[" + index + "].steps[1].meta.congested").value(true));
        }
    }

    @Test
    void placeRoutingCapturesOneTimeForEveryModeThroughTheLegacyNodeOverload() {
        Clock clock = mock(Clock.class);
        when(clock.getZone()).thenReturn(ZoneOffset.UTC);
        when(clock.instant()).thenReturn(
                Instant.parse("2026-10-04T23:49:59Z"),
                Instant.parse("2026-10-04T23:50:00Z"));
        RouteService timedService = new RouteService(registry, repository, true, clock);

        var routes = timedService.route(101, 102, Set.of());

        assertThat(routes).hasSize(3);
        assertThat(routes).allSatisfy(route -> {
            assertThat(route.summary().elevatorCongested()).isFalse();
            assertThat(route.steps().get(1).meta().congested()).isFalse();
        });
        verify(clock, times(1)).instant();
        verifyNoInteractions(repository);
    }

    @Test
    void validationDistinguishesMissingInactiveAndDisconnectedPlaces() throws Exception {
        mvc.perform(nodes(999, 999)).andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error.code").value("NODE_NOT_FOUND"));
        mvc.perform(get("/api/route").param("fromPlaceId", uuid(999).toString()).param("toPlaceId", uuid(999).toString()))
                .andExpect(status().isNotFound()).andExpect(jsonPath("$.error.code").value("PLACE_NOT_FOUND"));
        mvc.perform(nodes(51, 51)).andExpect(status().isConflict())
                .andExpect(jsonPath("$.error.code").value("PLACE_INACTIVE"));
        mvc.perform(nodes(31, 33)).andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error.code").value("ROUTE_NOT_FOUND"));
        mvc.perform(nodes(1, 31)).andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error.code").value("ROUTE_NOT_FOUND"));
    }

    @Test
    void ambiguousMissingAndMalformedEndpointParametersAreBadRequests() throws Exception {
        mvc.perform(nodes(31, 41).param("fromPlaceId", roomA.toString())).andExpect(status().isBadRequest());
        mvc.perform(get("/api/route").param("toNodeId", "41")).andExpect(status().isBadRequest());
        mvc.perform(get("/api/route").param("fromPlaceId", "invalid").param("toNodeId", "41"))
                .andExpect(status().isBadRequest());
        mvc.perform(nodes(31, 32).param("mode", "FASTEST")).andExpect(status().isBadRequest());
    }

    @Test
    void requestUsesOneSnapshotEvenIfRegistryPublishesAnother() {
        GraphSnapshot first = GraphSnapshot.of(nodes, edges, places);
        when(registry.snapshot()).thenReturn(first, GraphSnapshot.of(List.of(), List.of(), List.of()));
        assertThat(service.route(EndpointReference.node(31), EndpointReference.node(41), Set.of()))
                .isInstanceOf(RouteQueryResult.RoutesFound.class);
        verifyNoInteractions(repository);
    }

    @Test
    void disconnectedPrimaryDoesNotPreventAnotherDoorFromBeingUsed() throws Exception {
        when(registry.snapshot()).thenReturn(GraphSnapshot.of(nodes, List.of(edges.get(3)), places));
        mvc.perform(nodes(31, 41).param("mode", "SHORTEST")).andExpect(status().isOk())
                .andExpect(jsonPath("$.routes[0].from.usedNodeId").value(32))
                .andExpect(jsonPath("$.routes[0].to.usedNodeId").value(42));
    }

    @Test
    void buildingContextUsesVerifiedPlaceAnchorsRatherThanEverySymbolicNode() {
        GraphSnapshot graph = GraphSnapshot.of(nodes, edges, places);
        assertThat(graph.symbolicAncestor(31).id()).isEqualTo(1);
        assertThat(graph.symbolicAncestor(101).id()).isEqualTo(1);
        assertThat(graph.symbolicAncestor(61)).isNull();
        assertThat(graph.place(buildingA).accessNodeIds()).containsExactly(11L, 12L);
    }

    @Test
    void invalidMembershipCannotPublishACorruptSnapshot() {
        List<PlaceView> invalid = new ArrayList<>(places);
        invalid.set(0, place(buildingA, "BUILDING", null, 1L, "ACTIVE",
                member(1, "BUILDING_ANCHOR"), member(11, "ROOM_DOOR")));
        assertThatThrownBy(() -> GraphSnapshot.of(nodes, edges, invalid)).isInstanceOf(IllegalStateException.class);
    }

    private static MockHttpServletRequestBuilder nodes(long from, long to) {
        return get("/api/route").param("fromNodeId", Long.toString(from)).param("toNodeId", Long.toString(to));
    }

    private GraphNode node(long id, NodeType type, Long parent) {
        return new GraphNode(id, 37.55 + id * 0.00001, 126.92, "1", 1, type, "node-" + id,
                "node-" + id, parent, Map.of());
    }

    private PlaceMember member(long id, String role) {
        GraphNode n = nodes.stream().filter(node -> node.id() == id).findFirst().orElseThrow();
        return new PlaceMember(id, role, false, n.name(), n.lat(), n.lng(), n.floor(), n.floorOrder(),
                n.nodeType().name(), null);
    }

    private PlaceView place(UUID id, String kind, UUID building, Long legacy, String state, PlaceMember... members) {
        return new PlaceView(id, kind, "place-" + id, building, "1", 1, "501", true, state, legacy,
                0, List.of(members), List.of());
    }

    private static UUID uuid(long id) {
        return new UUID(0, id);
    }
}
