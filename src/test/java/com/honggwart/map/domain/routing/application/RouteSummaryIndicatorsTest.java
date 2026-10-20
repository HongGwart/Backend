package com.honggwart.map.domain.routing.application;

import static com.honggwart.map.helper.GraphFixtures.edge;
import static com.honggwart.map.helper.GraphFixtures.node;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import com.honggwart.map.domain.graph.domain.EdgeType;
import com.honggwart.map.domain.node.dao.NodeRepository;
import com.honggwart.map.domain.node.domain.Node;
import com.honggwart.map.domain.routing.domain.RouteResult;
import com.honggwart.map.domain.routing.domain.RoutingMode;
import com.honggwart.map.domain.routing.domain.graph.EdgeRef;
import com.honggwart.map.domain.routing.domain.graph.GraphNode;
import com.honggwart.map.domain.routing.domain.graph.GraphSnapshot;
import com.honggwart.map.domain.routing.domain.instruction.RouteStep;
import com.honggwart.map.domain.routing.domain.instruction.StepType;

/** 실제 경로를 유지하며 붙이는 실내 보행 비율과 예상 도착 시각 기준 혼잡 정보. */
class RouteSummaryIndicatorsTest {
    private static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");
    private static final LocalDateTime QUIET = LocalDateTime.of(2026, 10, 5, 10, 20);
    private static final LocalDateTime BEFORE_BUSY = LocalDateTime.of(2026, 10, 5, 8, 45);

    private final NodeRepository repository = mock(NodeRepository.class);
    private final GraphRegistry registry = mock(GraphRegistry.class);

    @BeforeEach
    void setUp() {
        // 420m / 1.2m/s = 350초. 08:45 요청은 첫 엘리베이터에 08:50:50 도착한다.
        graph(List.of(point(1, 1), point(2, 1), point(3, 3)), List.of(
                edge(10, 1, 2, 420, EdgeType.OUTDOOR_PATH, false),
                edge(11, 2, 3, 30, EdgeType.ELEVATOR, true)));
    }

    @Test
    void elevatorWeightDoesNotIncreaseIndoorWalkingPercentOrDistance() {
        RouteResult route = route(1, 3, QUIET);

        assertThat(route.summary().distanceMeters()).isEqualTo(420.0);
        assertThat(route.summary().durationSeconds()).isEqualTo(398);
        assertThat(route.summary().indoorPercent()).isZero();
    }

    @Test
    void indoorPercentIncludesStairsAndRoundsTheWalkingShare() {
        graph(List.of(point(1, 1), point(2, 1), point(3, 2), point(4, 2), point(5, 3)), List.of(
                edge(10, 1, 2, 50, EdgeType.CORRIDOR, true),
                edge(11, 2, 3, 17, EdgeType.STAIR, true),
                edge(12, 3, 4, 133, EdgeType.OUTDOOR_PATH, false),
                edge(13, 4, 5, 999, EdgeType.ELEVATOR, true)));

        RouteResult route = route(1, 5, QUIET);

        assertThat(route.summary().distanceMeters()).isEqualTo(200.0);
        assertThat(route.summary().indoorPercent()).isEqualTo(34); // 67 / 200 = 33.5%
    }

    @ParameterizedTest
    @CsvSource({"true,100", "false,0"})
    void whollyIndoorOrOutdoorWalkHasAnExactPercentage(boolean indoor, int expected) {
        graph(List.of(point(1, 1), point(2, 1)), List.of(
                edge(10, 1, 2, 12, EdgeType.CORRIDOR, indoor)));

        RouteResult route = route(1, 2, QUIET);

        assertThat(route.summary().indoorPercent()).isEqualTo(expected);
        assertThat(route.summary().elevatorCongested()).isFalse();
    }

    @Test
    void legacyZeroLengthPathHasZeroPercentAndNoCongestion() {
        RouteResult route = route(1, 1, BEFORE_BUSY);

        assertThat(route.summary().distanceMeters()).isZero();
        assertThat(route.summary().indoorPercent()).isZero();
        assertThat(route.summary().elevatorCongested()).isFalse();
    }

    @Test
    void zeroWalkingDistanceElevatorStillHasTravelTimeAndCongestion() {
        RouteResult route = route(2, 3, BEFORE_BUSY.withMinute(55));

        assertThat(route.summary().distanceMeters()).isZero();
        assertThat(route.summary().durationSeconds()).isEqualTo(48);
        assertThat(route.summary().indoorPercent()).isZero();
        assertThat(route.summary().elevatorCongested()).isTrue();
        assertThat(elevatorSteps(route)).hasSize(1);
        assertThat(elevatorSteps(route).getFirst().meta().congested()).isTrue();
    }

    @Test
    void actualElevatorBoardingContributesToSummaryWithoutAFloorChangeStep() {
        graph(List.of(point(1, 1), point(2, 1)), List.of(
                edge(10, 1, 2, 30, EdgeType.ELEVATOR, true)));

        RouteResult route = route(1, 2, BEFORE_BUSY.withMinute(55));

        assertThat(route.summary().elevatorCongested()).isTrue();
        assertThat(route.summary().indoorPercent()).isZero();
        assertThat(route.summary().durationSeconds()).isEqualTo(40);
        assertThat(route.summary().floorChanges()).isZero();
        assertThat(elevatorSteps(route)).isEmpty();
    }

    @Test
    void marksCongestionWhenArrivingInWindow() {
        RouteResult route = route(1, 3, BEFORE_BUSY);

        assertThat(route.summary().elevatorCongested()).isTrue();
        assertThat(elevatorSteps(route).getFirst().meta().congested()).isTrue();
    }

    @Test
    void requestDuringCongestionCanArriveAfterTheWindow() {
        RouteResult route = route(1, 3, BEFORE_BUSY.withMinute(55));

        assertThat(route.summary().elevatorCongested()).isFalse(); // 도착 09:00:50
        assertThat(elevatorSteps(route).getFirst().meta().congested()).isFalse();
    }

    @Test
    void noCongestionOutsideWindowOrOnWeekend() {
        assertThat(route(1, 3, QUIET).summary().elevatorCongested()).isFalse();
        assertThat(route(1, 3, BEFORE_BUSY.withDayOfMonth(3)).summary().elevatorCongested()).isFalse();
    }

    @Test
    void seoulTimeIsUsedEvenWhenTheClockZoneIsUtc() {
        Clock utc = Clock.fixed(BEFORE_BUSY.atZone(SEOUL).toInstant(), ZoneOffset.UTC);
        RouteResult route = new RouteService(registry, repository, utc)
                .route(1, 3, Set.of(RoutingMode.SHORTEST)).getFirst();

        assertThat(route.summary().elevatorCongested()).isTrue();
    }

    @Test
    void laterBoardingIncludesEarlierWalkingStairsAndElevatorWaitAndRide() {
        graph(List.of(point(1, 1), point(2, 1), point(3, 2), point(4, 3),
                point(5, 3), point(6, 4)), List.of(
                edge(10, 1, 2, 1.2, EdgeType.CORRIDOR, true),
                edge(11, 2, 3, 1, EdgeType.STAIR, true),
                edge(12, 3, 4, 1, EdgeType.ELEVATOR, true),
                edge(13, 4, 5, 1.2, EdgeType.CORRIDOR, true),
                edge(14, 5, 6, 1, EdgeType.ELEVATOR, true)));

        RouteResult route = route(1, 6, BEFORE_BUSY.withMinute(49));

        // 첫 탑승 08:49:17, 44초 탑승 + 1초 보행 후 두 번째 탑승은 08:50:02다.
        assertThat(elevatorSteps(route)).extracting(step -> step.meta().congested())
                .containsExactly(false, true);
        assertThat(route.summary().elevatorCongested()).isTrue();
        assertThat(route.summary().durationSeconds()).isEqualTo(106);
        assertThat(route.steps()).filteredOn(step -> step.meta() != null
                        && step.meta().transport() == EdgeType.STAIR)
                .allSatisfy(step -> assertThat(step.meta().congested()).isNull());
    }

    @Test
    void allModesShareOneCapturedRequestTime() {
        Clock clock = mock(Clock.class);
        when(clock.getZone()).thenReturn(SEOUL);
        when(clock.instant()).thenReturn(
                BEFORE_BUSY.withMinute(44).atZone(SEOUL).toInstant(),
                BEFORE_BUSY.atZone(SEOUL).toInstant());

        List<RouteResult> routes = new RouteService(registry, repository, clock).route(1, 3, Set.of());

        assertThat(routes).extracting(RouteResult::mode).containsExactly(
                RoutingMode.SHORTEST, RoutingMode.INDOOR_PREFERRED, RoutingMode.STAIR_AVOIDANCE);
        assertThat(routes).allSatisfy(route -> {
            assertThat(route.summary().elevatorCongested()).isFalse(); // 모두 도착 08:49:50
            assertThat(elevatorSteps(route).getFirst().meta().congested()).isFalse();
        });
        verify(clock, times(1)).instant();
    }

    @Test
    void congestionChangesOnlyIndicatorsAndNeverSelectedRouteOrExistingMetrics() {
        graph(List.of(point(1, 1), point(2, 1), point(3, 3), point(4, 1)), List.of(
                edge(10, 1, 2, 420, EdgeType.OUTDOOR_PATH, false),
                edge(11, 2, 3, 30, EdgeType.ELEVATOR, true),
                edge(12, 1, 4, 600, EdgeType.OUTDOOR_PATH, false),
                edge(13, 4, 3, 30, EdgeType.STAIR, true)));
        List<RouteResult> quiet = new RouteService(registry, repository, clock(QUIET)).route(1, 3, Set.of());
        List<RouteResult> busy = new RouteService(registry, repository, clock(BEFORE_BUSY)).route(1, 3, Set.of());

        assertThat(busy).hasSameSizeAs(quiet);
        for (int i = 0; i < quiet.size(); i++) {
            RouteResult before = quiet.get(i);
            RouteResult after = busy.get(i);
            assertThat(before.summary().elevatorCongested()).isFalse();
            assertThat(after.summary().elevatorCongested()).isTrue();
            assertThat(after).usingRecursiveComparison()
                    .ignoringFields("summary.elevatorCongested", "steps.meta.congested")
                    .isEqualTo(before);
        }
    }

    private void graph(List<GraphNode> nodes, List<EdgeRef> edges) {
        when(registry.snapshot()).thenReturn(GraphSnapshot.of(nodes, edges));
        for (GraphNode node : nodes) {
            when(repository.findById(node.id())).thenReturn(Optional.of(Node.builder()
                    .id(node.id()).nodeType(node.nodeType()).build()));
        }
    }

    private static GraphNode point(long id, int floor) {
        return node(id, 37.55 + id * 0.0001, 126.92, floor);
    }

    private RouteResult route(long from, long to, LocalDateTime now) {
        return new RouteService(registry, repository, clock(now))
                .route(from, to, Set.of(RoutingMode.SHORTEST)).getFirst();
    }

    private static Clock clock(LocalDateTime now) {
        return Clock.fixed(now.atZone(SEOUL).toInstant(), SEOUL);
    }

    private static List<RouteStep> elevatorSteps(RouteResult route) {
        return route.steps().stream()
                .filter(step -> step.type() == StepType.FLOOR_CHANGE
                        && step.meta().transport() == EdgeType.ELEVATOR)
                .toList();
    }
}
