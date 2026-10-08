package com.honggwart.map.domain.routing.domain.instruction;

import static com.honggwart.map.helper.GraphFixtures.child;
import static com.honggwart.map.helper.GraphFixtures.node;
import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import com.honggwart.map.domain.graph.domain.EdgeType;
import com.honggwart.map.domain.node.domain.NodeType;
import com.honggwart.map.domain.routing.domain.graph.EdgeRef;
import com.honggwart.map.domain.routing.domain.graph.GraphNode;
import com.honggwart.map.domain.routing.domain.graph.GraphSnapshot;

class ElevatorStepExtractorTest {

    @Test
    void mergesFloorLayersAndSeparatesWalkingInBothDirections() {
        List<GraphNode> nodes = List.of(building(100), inside(1, 2), inside(2, 2),
                inside(3, 3), inside(4, 4), inside(5, 5), inside(6, 5));
        List<EdgeRef> edges = List.of(edge(11, 1, 2, EdgeType.CORRIDOR, 12, 2),
                edge(12, 2, 3, EdgeType.ELEVATOR, 3, 2),
                edge(13, 3, 4, EdgeType.ELEVATOR, 3, 3),
                edge(14, 4, 5, EdgeType.ELEVATOR, 3, 4),
                edge(15, 5, 6, EdgeType.CORRIDOR, 36, 5));
        GraphSnapshot graph = GraphSnapshot.of(nodes, edges);
        for (boolean reverse : List.of(false, true)) {
            List<Long> path = new ArrayList<>(List.of(1L, 2L, 3L, 4L, 5L, 6L));
            List<Long> edgePath = new ArrayList<>(List.of(11L, 12L, 13L, 14L, 15L));
            if (reverse) {
                Collections.reverse(path);
                Collections.reverse(edgePath);
            }
            List<RouteStep> steps = StepExtractor.extract(graph, path, edgePath);
            assertThat(steps).extracting(RouteStep::type).containsExactly(
                    StepType.DEPART, StepType.WALK, StepType.FLOOR_CHANGE, StepType.WALK, StepType.ARRIVE);
            RouteStep elevator = steps.get(2);
            assertThat(elevator.polylineRange()).isEqualTo(new RouteStep.PolylineRange(1, 4));
            assertThat(elevator.distanceMeters()).isZero();
            assertThat(elevator.durationSeconds()).isEqualTo(52);
            assertThat(elevator.bearing()).isNull();
            assertThat(elevator.meta().fromFloor()).isEqualTo(reverse ? "5" : "2");
            assertThat(elevator.meta().toFloor()).isEqualTo(reverse ? "2" : "5");
            assertThat(elevator.instruction()).isEqualTo(reverse
                    ? "엘리베이터로 2층까지 내려가세요" : "엘리베이터로 5층까지 올라가세요");
            RouteStep walk = steps.get(3);
            assertThat(walk.polylineRange()).isEqualTo(new RouteStep.PolylineRange(4, 5));
            assertThat(walk.distanceMeters()).isEqualTo(reverse ? 12 : 36);
            assertThat(walk.durationSeconds()).isEqualTo(reverse ? 10 : 30);
            assertThat(walk.instruction()).isEqualTo("엘리베이터에서 내려 이동하세요");
            assertThat(walk.meta()).isNull();
            assertThat(walk.bearing()).isNotNull();
            assertThat(walk.context().floor()).isEqualTo(reverse ? "2" : "5");
            assertThat(walk.context().buildingNodeId()).isEqualTo(100L);
            assertThat(walk.lat()).isEqualTo(graph.node(path.get(4)).lat());
            assertThat(walk.road()).isEqualTo("복도");
            assertPartition(steps, 5, 48);
        }
    }

    @Test
    void destinationAtLandingDoesNotAddEmptyWalk() {
        List<RouteStep> steps = extract(List.of(building(100), inside(1, 2), inside(2, 3), inside(3, 5)),
                List.of(edge(11, 1, 2, EdgeType.ELEVATOR, 3, 2),
                        edge(12, 2, 3, EdgeType.ELEVATOR, 6, 3)));
        assertThat(steps).extracting(RouteStep::type).containsExactly(
                StepType.DEPART, StepType.FLOOR_CHANGE, StepType.ARRIVE);
        assertThat(steps.get(1).polylineRange()).isEqualTo(new RouteStep.PolylineRange(0, 2));
        assertThat(steps.get(1).durationSeconds()).isEqualTo(52);
        assertPartition(steps, 2, 0);
    }

    @Test
    void walkingBetweenElevatorsKeepsTwoRides() {
        List<RouteStep> steps = extract(List.of(building(100), inside(1, 2), inside(2, 3),
                        inside(3, 3), inside(4, 5), inside(5, 5)),
                List.of(edge(11, 1, 2, EdgeType.ELEVATOR, 3, 2),
                        edge(12, 2, 3, EdgeType.CORRIDOR, 6, 3),
                        edge(13, 3, 4, EdgeType.ELEVATOR, 6, 3),
                        edge(14, 4, 5, EdgeType.CORRIDOR, 12, 5)));
        assertThat(steps).extracting(RouteStep::type).containsExactly(StepType.DEPART,
                StepType.FLOOR_CHANGE, StepType.WALK, StepType.FLOOR_CHANGE, StepType.WALK, StepType.ARRIVE);
        assertThat(steps).filteredOn(s -> s.type() == StepType.FLOOR_CHANGE)
                .extracting(RouteStep::distanceMeters).containsExactly(0.0, 0.0);
        assertThat(steps).filteredOn(s -> s.type() == StepType.FLOOR_CHANGE)
                .extracting(RouteStep::durationSeconds).containsExactly(44L, 48L);
        assertPartition(steps, 4, 18);
    }

    @Test
    void directionOrTransportChangeStartsAnotherFloorChange() {
        for (EdgeType second : List.of(EdgeType.ELEVATOR, EdgeType.STAIR)) {
            List<RouteStep> steps = extract(List.of(building(100), inside(1, 2), inside(2, 5), inside(3, 3)),
                    List.of(edge(11, 1, 2, EdgeType.ELEVATOR, 9, 2),
                            edge(12, 2, 3, second, 6, 5)));
            assertThat(steps).extracting(RouteStep::type).containsExactly(StepType.DEPART,
                    StepType.FLOOR_CHANGE, StepType.FLOOR_CHANGE, StepType.ARRIVE);
            assertThat(steps).filteredOn(s -> s.type() == StepType.FLOOR_CHANGE)
                    .extracting(RouteStep::durationSeconds).containsExactly(52L, second == EdgeType.ELEVATOR ? 48L : 32L);
            assertPartition(steps, 2, second == EdgeType.STAIR ? 6 : 0);
        }
    }

    @Test
    void landingExitIsAPointEventBeforeWalking() {
        List<EdgeRef> edges = List.of(edge(11, 1, 2, EdgeType.ELEVATOR, 9, 2),
                new EdgeRef(12, 2, 3, 12, EdgeType.OUTDOOR_PATH, false, true, Map.of(), 5L, false));
        List<RouteStep> steps = extract(List.of(building(100), inside(1, 2), inside(2, 5), inside(3, 5)), edges);
        assertThat(steps).extracting(RouteStep::type).containsExactly(StepType.DEPART,
                StepType.FLOOR_CHANGE, StepType.EXIT_BUILDING, StepType.WALK, StepType.ARRIVE);
        assertThat(steps.get(1).distanceMeters()).isZero();
        assertThat(steps.get(2).distanceMeters()).isZero();
        assertThat(steps.get(3).distanceMeters()).isEqualTo(12);
        assertPartition(steps, 2, 12);
    }

    @Test
    void sharedOwnerBoundaryIsNotMergedAndEntryStartsWalking() {
        GraphNode shared1 = new GraphNode(1, 37.55, 126.92, null, 0,
                NodeType.VERTICAL_LINK, null, null, null, Map.of(), 90L);
        GraphNode shared2 = new GraphNode(2, 37.551, 126.92, null, 0,
                NodeType.VERTICAL_LINK, null, null, null, Map.of(), 91L);
        List<RouteStep> steps = extract(List.of(building(100), shared1, shared2, inside(3, 5), inside(4, 5)),
                List.of(sharedEdge(11, 1, 2, 90), sharedEdge(12, 2, 3, 91),
                        edge(13, 3, 4, EdgeType.CORRIDOR, 12, 5)));
        assertThat(steps).extracting(RouteStep::type).containsExactly(StepType.DEPART,
                StepType.FLOOR_CHANGE, StepType.FLOOR_CHANGE, StepType.ENTER_BUILDING, StepType.WALK, StepType.ARRIVE);
        assertThat(steps).filteredOn(s -> s.type() == StepType.FLOOR_CHANGE)
                .allSatisfy(s -> {
                    assertThat(s.meta().fromFloor()).isNull();
                    assertThat(s.meta().toFloor()).isNull();
                    assertThat(s.distanceMeters()).isZero();
                    assertThat(s.durationSeconds()).isEqualTo(43);
                });
        assertPartition(steps, 3, 12);
    }

    @Test
    void differentBuildingsDoNotMergeEvenWhenDirectionMatches() {
        List<RouteStep> steps = extract(List.of(building(100), building(200), inside(1, 2), inside(2, 3),
                        child(3, 37.553, 126.92, 4, NodeType.VERTICAL_LINK, null, 200L),
                        child(4, 37.554, 126.92, 5, NodeType.VERTICAL_LINK, null, 200L)),
                List.of(edge(11, 1, 2, EdgeType.ELEVATOR, 3, 2),
                        edge(12, 2, 3, EdgeType.ELEVATOR, 3, 3),
                        edge(13, 3, 4, EdgeType.ELEVATOR, 3, 4)));
        assertThat(steps).filteredOn(s -> s.type() == StepType.FLOOR_CHANGE)
                .extracting(RouteStep::instruction).containsExactly("엘리베이터로 3층까지 올라가세요",
                        "엘리베이터를 이용하세요", "엘리베이터로 5층까지 올라가세요");
        assertPartition(steps, 3, 0);
    }

    private static List<RouteStep> extract(List<GraphNode> nodes, List<EdgeRef> edges) {
        List<Long> path = new ArrayList<>();
        path.add(edges.getFirst().fromNodeId());
        edges.forEach(e -> path.add(e.toNodeId()));
        return StepExtractor.extract(GraphSnapshot.of(nodes, edges), path,
                edges.stream().map(EdgeRef::edgeId).toList());
    }

    private static void assertPartition(List<RouteStep> steps, int end, double distance) {
        int previous = 0;
        for (RouteStep step : steps) {
            assertThat(step.polylineRange().start()).isEqualTo(previous);
            previous = step.polylineRange().end();
        }
        assertThat(previous).isEqualTo(end);
        assertThat(steps.stream().mapToDouble(RouteStep::distanceMeters).sum()).isEqualTo(distance);
    }

    private static GraphNode building(long id) {
        return node(id, 37.55, 126.92, 0, NodeType.SYMBOLIC, "건물 " + id);
    }

    private static GraphNode inside(long id, int floor) {
        return child(id, 37.55 + id * 0.0001, 126.92, floor, NodeType.VERTICAL_LINK, null, 100L);
    }

    private static EdgeRef edge(long id, long from, long to, EdgeType type, double weight, long owner) {
        return new EdgeRef(id, from, to, weight, type, true, true,
                type == EdgeType.CORRIDOR ? Map.of("corridorName", "복도") : Map.of(), owner, false);
    }

    private static EdgeRef sharedEdge(long id, long from, long to, long owner) {
        return new EdgeRef(id, from, to, 3, EdgeType.ELEVATOR, true, true, Map.of(), owner, true);
    }
}
