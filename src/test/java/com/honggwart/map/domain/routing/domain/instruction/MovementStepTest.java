package com.honggwart.map.domain.routing.domain.instruction;

import static com.honggwart.map.helper.GraphFixtures.edge;
import static com.honggwart.map.helper.GraphFixtures.node;
import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import com.honggwart.map.domain.graph.domain.EdgeType;
import com.honggwart.map.domain.routing.domain.graph.GraphSnapshot;

class MovementStepTest {
    @Test
    void departureTurnAndArrivalArePointsBetweenWalkingSegments() {
        GraphSnapshot graph = GraphSnapshot.of(List.of(
                        node(1, 37.55, 126.92, 0), node(2, 37.551, 126.92, 0),
                        node(3, 37.551, 126.921, 0)),
                List.of(edge(11, 1, 2, 12, EdgeType.OUTDOOR_PATH, false),
                        edge(12, 2, 3, 24, EdgeType.OUTDOOR_PATH, false)));
        List<RouteStep> steps = StepExtractor.extract(graph, List.of(1L, 2L, 3L), List.of(11L, 12L));

        assertThat(steps).extracting(RouteStep::type).containsExactly(
                StepType.DEPART, StepType.WALK, StepType.TURN_RIGHT, StepType.WALK, StepType.ARRIVE);
        assertThat(steps).extracting(RouteStep::distanceMeters).containsExactly(0.0, 12.0, 0.0, 24.0, 0.0);
        assertThat(steps).extracting(RouteStep::durationSeconds).containsExactly(0L, 10L, 0L, 20L, 0L);
        assertPartition(steps, 2);
    }

    @ParameterizedTest
    @EnumSource(value = EdgeType.class, names = {"STAIR", "ELEVATOR"})
    void floorChangeContainsOnlyVerticalTravel(EdgeType transport) {
        GraphSnapshot graph = GraphSnapshot.of(List.of(
                        node(1, 37.55, 126.92, 2), node(2, 37.551, 126.92, 2),
                        node(3, 37.551, 126.92, 5), node(4, 37.552, 126.92, 5)),
                List.of(edge(11, 1, 2, 12, EdgeType.CORRIDOR, true),
                        edge(12, 2, 3, 9, transport, true),
                        edge(13, 3, 4, 24, EdgeType.CORRIDOR, true)));
        List<RouteStep> steps = StepExtractor.extract(graph, List.of(1L, 2L, 3L, 4L), List.of(11L, 12L, 13L));

        assertThat(steps).extracting(RouteStep::type).containsExactly(
                StepType.DEPART, StepType.WALK, StepType.FLOOR_CHANGE, StepType.WALK, StepType.ARRIVE);
        assertThat(steps).extracting(RouteStep::distanceMeters)
                .containsExactly(0.0, 12.0, transport == EdgeType.ELEVATOR ? 0.0 : 9.0, 24.0, 0.0);
        assertThat(steps).extracting(RouteStep::durationSeconds).containsExactly(0L, 10L, transport == EdgeType.ELEVATOR ? 52L : 48L, 20L, 0L);
        assertThat(steps.get(2).polylineRange()).isEqualTo(new RouteStep.PolylineRange(1, 2));
        assertThat(steps.get(3).context().floor()).isEqualTo("5");
        assertPartition(steps, 3);
    }

    @Test
    void outdoorVerticalCoordinatesDoNotCreateOverlappingTurnEvents() {
        GraphSnapshot graph = GraphSnapshot.of(List.of(
                        node(1, 37.55, 126.92, 2), node(2, 37.551, 126.92, 3),
                        node(3, 37.551, 126.921, 5), node(4, 37.552, 126.921, 5)),
                List.of(edge(11, 1, 2, 3, EdgeType.ELEVATOR, false),
                        edge(12, 2, 3, 6, EdgeType.ELEVATOR, false),
                        edge(13, 3, 4, 12, EdgeType.OUTDOOR_PATH, false)));
        List<RouteStep> steps = StepExtractor.extract(graph, List.of(1L, 2L, 3L, 4L), List.of(11L, 12L, 13L));

        assertThat(steps).extracting(RouteStep::type).containsExactly(
                StepType.DEPART, StepType.FLOOR_CHANGE, StepType.WALK, StepType.ARRIVE);
        assertThat(steps).extracting(RouteStep::distanceMeters).containsExactly(0.0, 0.0, 12.0, 0.0);
        assertThat(steps.get(1).durationSeconds()).isEqualTo(52);
        assertPartition(steps, 3);
    }

    private static void assertPartition(List<RouteStep> steps, int destination) {
        int end = 0;
        for (RouteStep step : steps) {
            assertThat(step.polylineRange().start()).isEqualTo(end);
            end = step.polylineRange().end();
            if (step.type() == StepType.WALK || step.type() == StepType.FLOOR_CHANGE) {
                assertThat(end).isGreaterThan(step.polylineRange().start());
            } else {
                assertThat(end).isEqualTo(step.polylineRange().start());
                assertThat(step.distanceMeters()).isZero();
                assertThat(step.durationSeconds()).isZero();
            }
        }
        assertThat(end).isEqualTo(destination);
    }
}
