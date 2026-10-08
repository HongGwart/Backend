package com.honggwart.map.domain.routing.domain.instruction;

import static com.honggwart.map.helper.GraphFixtures.child;
import static com.honggwart.map.helper.GraphFixtures.edge;
import static com.honggwart.map.helper.GraphFixtures.node;
import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import com.honggwart.map.domain.graph.domain.EdgeType;
import com.honggwart.map.domain.node.domain.NodeType;
import com.honggwart.map.domain.routing.domain.graph.EdgeRef;
import com.honggwart.map.domain.routing.domain.graph.GraphNode;
import com.honggwart.map.domain.routing.domain.graph.GraphSnapshot;

class SharedPathStepExtractorTest {

    @Test
    void indoorSharedPassageExitsAndEntersActualBuildingsInBothDirections() {
        GraphSnapshot graph = GraphSnapshot.of(
                List.of(building(100, "A동"), building(200, "B동"),
                        inside(1, 100, 4), inside(2, 100, 4), shared(3, 90),
                        inside(4, 200, 1), inside(5, 200, 1)),
                List.of(edge(11, 1, 2, 10, EdgeType.CORRIDOR, true),
                        owned(12, 2, 3, EdgeType.CORRIDOR, true, 90, true),
                        owned(13, 3, 4, EdgeType.CORRIDOR, true, 90, true),
                        edge(14, 4, 5, 10, EdgeType.CORRIDOR, true)));

        assertPassage(StepExtractor.extract(graph, List.of(1L, 2L, 3L, 4L, 5L),
                List.of(11L, 12L, 13L, 14L)), "A동", "B동", 200, "1");
        assertPassage(StepExtractor.extract(graph, List.of(5L, 4L, 3L, 2L, 1L),
                List.of(14L, 13L, 12L, 11L)), "B동", "A동", 100, "4");
        assertThat(StepExtractor.polylineIndoorFlags(graph, 5, List.of(11L, 12L, 13L, 14L)))
                .containsOnly(true);
    }

    @Test
    void horizontalG4ToH1CrossingDoesNotInventDownstairsAndH1ToH2GoesUp() {
        GraphSnapshot graph = GraphSnapshot.of(
                List.of(building(100, "G동"), building(200, "H동"),
                        inside(1, 100, 4), inside(2, 100, 4),
                        inside(3, 200, 1), inside(4, 200, 2)),
                List.of(edge(11, 1, 2, 10, EdgeType.CORRIDOR, true),
                        edge(12, 2, 3, 10, EdgeType.CORRIDOR, true),
                        edge(13, 3, 4, 10, EdgeType.STAIR, true)));

        List<RouteStep> steps = StepExtractor.extract(graph, List.of(1L, 2L, 3L, 4L),
                List.of(11L, 12L, 13L));

        assertThat(steps).extracting(RouteStep::type).containsExactly(StepType.DEPART, StepType.WALK,
                StepType.EXIT_BUILDING, StepType.WALK, StepType.ENTER_BUILDING, StepType.FLOOR_CHANGE, StepType.ARRIVE);
        assertThat(steps.get(2).context().floor()).isNull();
        assertThat(steps.get(4).context().buildingName()).isEqualTo("H동");
        assertThat(steps.get(5).instruction()).isEqualTo("계단으로 2층까지 올라가세요");
        assertThat(steps.get(5).meta().fromFloor()).isEqualTo("1");
        assertThat(steps.get(5).context().floor()).isEqualTo("2");
        assertThat(steps.stream().mapToDouble(RouteStep::distanceMeters).sum()).isEqualTo(30);
    }

    @Test
    void sharedEdgeBetweenTwoEntrancesOfOneBuildingStillUsesSharedContext() {
        GraphSnapshot graph = GraphSnapshot.of(
                List.of(building(100, "A동"), inside(1, 100, 2), inside(2, 100, 2)),
                List.of(owned(11, 1, 2, EdgeType.CORRIDOR, true, 90, true)));

        assertThat(StepExtractor.extract(graph, List.of(1L, 2L), List.of(11L)))
                .allSatisfy(step -> {
                    assertThat(step.context().indoor()).isTrue();
                    assertThat(step.context().buildingNodeId()).isNull();
                    assertThat(step.context().floor()).isNull();
                });
    }

    @Test
    void sharedStairsAndElevatorsUseNeutralInstructionsAndPreserveReverseMetadata() {
        for (EdgeType transport : List.of(EdgeType.STAIR, EdgeType.ELEVATOR)) {
            EdgeRef sharedEdge = owned(11, 1, 2, transport, false, 90, true);
            GraphSnapshot graph = GraphSnapshot.of(List.of(shared(1, 90), shared(2, 91)),
                    List.of(sharedEdge));
            assertThat(graph.neighbors(2).getFirst().ownerLayerId()).isEqualTo(90L);
            assertThat(graph.neighbors(2).getFirst().sharedScope()).isTrue();

            for (List<Long> path : List.of(List.of(1L, 2L), List.of(2L, 1L))) {
                assertThat(StepExtractor.extract(graph, path, List.of(11L)))
                        .filteredOn(step -> step.type() == StepType.FLOOR_CHANGE)
                        .singleElement().satisfies(step -> {
                            assertThat(step.instruction()).isEqualTo(transport == EdgeType.STAIR
                                    ? "계단을 이용하세요" : "엘리베이터를 이용하세요");
                            assertThat(step.meta().transport()).isEqualTo(transport);
                            assertThat(step.meta().fromFloor()).isNull();
                            assertThat(step.meta().toFloor()).isNull();
                            assertThat(step.meta().fromFloorOrder()).isZero();
                            assertThat(step.meta().toFloorOrder()).isZero();
                            assertThat(step.context().floor()).isNull();
                            assertThat(step.context().buildingNodeId()).isNull();
                            assertThat(step.context().indoor()).isFalse();
                        });
            }
        }
    }

    @Test
    void consecutiveSharedStairsSplitAtOwnerAndIndoorBoundaries() {
        GraphSnapshot graph = GraphSnapshot.of(
                List.of(shared(1, 90), shared(2, 90), shared(3, 91), shared(4, 91)),
                List.of(owned(11, 1, 2, EdgeType.STAIR, true, 90, true),
                        owned(12, 2, 3, EdgeType.STAIR, true, 91, true),
                        owned(13, 3, 4, EdgeType.STAIR, false, 91, true)));

        List<RouteStep> steps = StepExtractor.extract(graph, List.of(1L, 2L, 3L, 4L),
                List.of(11L, 12L, 13L));

        assertThat(steps).filteredOn(step -> step.type() == StepType.FLOOR_CHANGE)
                .hasSize(3).extracting(step -> step.polylineRange().start()).containsExactly(0, 1, 2);
        assertThat(steps).filteredOn(step -> step.polylineRange().start() == 2)
                .extracting(RouteStep::type).containsExactly(StepType.EXIT_BUILDING, StepType.FLOOR_CHANGE);
        assertThat(steps).filteredOn(step -> step.type() == StepType.EXIT_BUILDING)
                .singleElement().satisfies(step -> {
                    assertThat(step.instruction()).isEqualTo("실외 경로로 이동하세요");
                    assertThat(step.context().indoor()).isFalse();
                });
        assertThat(steps.stream().mapToDouble(RouteStep::distanceMeters).sum()).isEqualTo(30);
    }

    @Test
    void consecutiveBuildingSharedBuildingStairsNeverCompareUnrelatedFloorNumbers() {
        GraphSnapshot graph = GraphSnapshot.of(
                List.of(building(100, "A동"), building(200, "B동"),
                        inside(1, 100, 3), inside(2, 100, 4),
                        inside(3, 200, 1), inside(4, 200, 2)),
                List.of(edge(11, 1, 2, 10, EdgeType.STAIR, true),
                        edge(12, 2, 3, 10, EdgeType.STAIR, true),
                        edge(13, 3, 4, 10, EdgeType.STAIR, true)));

        assertThat(StepExtractor.extract(graph, List.of(1L, 2L, 3L, 4L), List.of(11L, 12L, 13L)))
                .filteredOn(step -> step.type() == StepType.FLOOR_CHANGE)
                .extracting(RouteStep::instruction).containsExactly("계단으로 4층까지 올라가세요",
                        "계단을 이용하세요", "계단으로 2층까지 올라가세요");
    }

    @Test
    void outdoorToCoveredSharedPassageDoesNotClaimABuilding() {
        GraphSnapshot graph = GraphSnapshot.of(
                List.of(shared(1, 90), shared(2, 90), shared(3, 90)),
                List.of(owned(11, 1, 2, EdgeType.OUTDOOR_PATH, false, 90, true),
                        owned(12, 2, 3, EdgeType.CORRIDOR, true, 90, true)));

        assertThat(StepExtractor.extract(graph, List.of(1L, 2L, 3L), List.of(11L, 12L)))
                .filteredOn(step -> step.type() == StepType.ENTER_BUILDING).singleElement()
                .satisfies(step -> {
                    assertThat(step.instruction()).isEqualTo("실내 공용 통로로 이동하세요");
                    assertThat(step.context().indoor()).isTrue();
                    assertThat(step.context().buildingNodeId()).isNull();
                });
    }

    private static void assertPassage(List<RouteStep> steps, String from, String to,
                                      long destinationBuildingId, String destinationFloor) {
        assertThat(steps).extracting(RouteStep::type).containsExactly(StepType.DEPART, StepType.WALK,
                StepType.EXIT_BUILDING, StepType.WALK, StepType.ENTER_BUILDING, StepType.WALK, StepType.ARRIVE);
        RouteStep exit = steps.get(2);
        assertThat(exit.instruction()).isEqualTo(from + "에서 공용 통로로 이동하세요");
        assertThat(exit.context().indoor()).isTrue();
        assertThat(exit.context().buildingNodeId()).isNull();
        assertThat(exit.context().floor()).isNull();
        assertThat(exit.context().floorOrder()).isZero();
        RouteStep enter = steps.get(4);
        assertThat(enter.instruction()).isEqualTo(to + " 안으로 들어가세요");
        assertThat(enter.context().buildingNodeId()).isEqualTo(destinationBuildingId);
        assertThat(enter.context().floor()).isEqualTo(destinationFloor);
        assertThat(steps.stream().mapToDouble(RouteStep::distanceMeters).sum()).isEqualTo(40);
    }

    private static GraphNode building(long id, String name) {
        return node(id, 37.55, 126.92, 0, NodeType.SYMBOLIC, name);
    }

    private static GraphNode inside(long id, long parent, int floor) {
        return child(id, 37.55 + id * 0.0001, 126.92, floor, NodeType.VERTICAL_LINK, null, parent);
    }

    private static GraphNode shared(long id, long layer) {
        return new GraphNode(id, 37.55 + id * 0.0001, 126.92, null, 0,
                NodeType.VERTICAL_LINK, null, null, null, Map.of(), layer);
    }

    private static EdgeRef owned(long id, long from, long to, EdgeType type,
                                  boolean indoor, long owner, boolean sharedScope) {
        return new EdgeRef(id, from, to, 10, type, indoor, true, Map.of(), owner, sharedScope);
    }
}
