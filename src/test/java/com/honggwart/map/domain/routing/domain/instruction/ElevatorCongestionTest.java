package com.honggwart.map.domain.routing.domain.instruction;

import static org.assertj.core.api.Assertions.assertThat;
import static com.honggwart.map.helper.GraphFixtures.child;
import static com.honggwart.map.helper.GraphFixtures.edge;
import static com.honggwart.map.helper.GraphFixtures.node;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.stream.IntStream;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import com.honggwart.map.domain.graph.domain.EdgeType;
import com.honggwart.map.domain.node.domain.NodeType;
import com.honggwart.map.domain.routing.domain.graph.EdgeRef;
import com.honggwart.map.domain.routing.domain.graph.GraphNode;
import com.honggwart.map.domain.routing.domain.graph.GraphSnapshot;

class ElevatorCongestionTest {

    private static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");

    @ParameterizedTest(name = "{0} → {1}")
    @DisplayName("평일 9시~18시 각 정각 10분 전부터 정각 직전까지만 혼잡이다")
    @CsvSource({
            "2026-10-05T08:49:59, false",
            "2026-10-05T08:50:00, true",
            "2026-10-05T08:59:59, true",
            "2026-10-05T09:00:00, false",
            "2026-10-05T12:55:00, true",
            "2026-10-05T17:50:00, true",
            "2026-10-05T18:00:00, false",
            "2026-10-05T18:50:00, false",
            "2026-10-05T07:55:00, false",
            "2026-10-06T08:55:00, true",
            "2026-10-07T08:55:00, true",
            "2026-10-08T08:55:00, true",
            "2026-10-09T08:55:00, true",
            "2026-10-03T08:55:00, false",
            "2026-10-04T08:55:00, false"
    })
    void congestionWindow(LocalDateTime time, boolean expected) {
        assertThat(ElevatorCongestion.isCongestedAt(time)).isEqualTo(expected);
    }

    @ParameterizedTest
    @ValueSource(ints = {8, 9, 10, 11, 12, 13, 14, 15, 16, 17})
    void allTenWindowsHaveExclusiveEnd(int hour) {
        LocalDateTime start = LocalDateTime.of(2026, 10, 19, hour, 50);
        assertThat(ElevatorCongestion.isCongestedAt(start.minusNanos(1))).isFalse();
        assertThat(ElevatorCongestion.isCongestedAt(start)).isTrue();
        assertThat(ElevatorCongestion.isCongestedAt(start.plusMinutes(10).minusNanos(1))).isTrue();
        assertThat(ElevatorCongestion.isCongestedAt(start.plusMinutes(10))).isFalse();
    }

    @ParameterizedTest
    @CsvSource({
            "2026-10-19T08:45:00,350,true",
            "2026-10-19T08:45:00,240,false",
            "2026-10-19T08:59:59,1,false",
            "2026-10-19T08:49:59,0.999,false",
            "2026-10-19T08:49:59,1,true",
            "2026-10-19T08:59:59,0.999,true"
    })
    void judgesByUnroundedArrival(LocalDateTime departure, double walkSeconds, boolean expected) {
        Path path = path(new int[]{1, 1, 3},
                edge(1, 1, 2, walkSeconds * 1.2, EdgeType.CORRIDOR, true),
                edge(2, 2, 3, 30, EdgeType.ELEVATOR, true));
        ElevatorCongestion.Assessment result = assess(path, departure.atZone(SEOUL).toInstant());
        assertThat(result.boardings()).containsExactlyEntriesOf(Map.of(1, expected));
        assertThat(result.anyCongested()).isEqualTo(expected);
        assertThat(elevatorSteps(path, result)).singleElement().satisfies(step -> {
            assertThat(step.meta().congested()).isEqualTo(expected);
            assertThat(step.meta().toFloor()).isEqualTo("3");
        });
    }

    @Test
    void precedingStairsAndElevatorWaitTravelAreIncluded() {
        Path path = path(new int[]{1, 1, 2, 3, 3, 4},
                edge(1, 1, 2, 1.2, EdgeType.CORRIDOR, true),
                edge(2, 2, 3, 1, EdgeType.STAIR, true),
                edge(3, 3, 4, 1, EdgeType.ELEVATOR, true),
                edge(4, 4, 5, 1.2, EdgeType.CORRIDOR, true),
                edge(5, 5, 6, 1, EdgeType.ELEVATOR, true));
        // 08:49 + 보행 1초 + 계단 16초 → 첫 탑승은 비혼잡.
        // 이어서 대기·문개폐 40초 + 층 이동 4초 + 보행 1초 → 08:50:02 재탑승은 혼잡.
        ElevatorCongestion.Assessment result = assess(path, at("2026-10-19T08:49:00"));
        assertThat(result.boardings()).containsExactlyInAnyOrderEntriesOf(Map.of(2, false, 4, true));
        assertThat(result.anyCongested()).isTrue();
        assertThat(elevatorSteps(path, result)).extracting(step -> step.meta().congested())
                .containsExactly(false, true);
        assertThat(result.mark(StepExtractor.extract(path.graph(), path.nodes(), path.edges())).stream()
                .filter(step -> step.meta() != null && step.meta().transport() == EdgeType.STAIR))
                .allSatisfy(step -> assertThat(step.meta().congested()).isNull());
    }

    @Test
    void continuousRideAcrossFloorLayersIsJudgedOnceInEitherDirection() {
        Path path = path(new int[]{1, 2, 3},
                new EdgeRef(1, 1, 2, 30, EdgeType.ELEVATOR, true, true, Map.of(), 10L, false),
                new EdgeRef(2, 2, 3, 30, EdgeType.ELEVATOR, true, true, Map.of(), 20L, false));
        for (Path direction : List.of(path, new Path(path.graph(), path.nodes().reversed(), path.edges().reversed()))) {
            ElevatorCongestion.Assessment result = assess(direction, at("2026-10-19T08:49:59"));
            // 중간층에서는 08:50 이후지만 이미 탑승했으므로 새 혼잡 판정을 하지 않는다.
            assertThat(result.boardings()).containsExactlyEntriesOf(Map.of(0, false));
            assertThat(result.anyCongested()).isFalse();
            assertThat(elevatorSteps(direction, result)).singleElement()
                    .satisfies(step -> assertThat(step.meta().congested()).isFalse());
        }
    }

    @Test
    void fractionalSegmentsAccumulateBeforeRounding() {
        Path path = path(new int[]{1, 1, 1, 1, 2},
                edge(1, 1, 2, 0.48, EdgeType.CORRIDOR, true),
                edge(2, 2, 3, 0.48, EdgeType.CORRIDOR, true),
                edge(3, 3, 4, 0.48, EdgeType.CORRIDOR, true),
                edge(4, 4, 5, 1, EdgeType.ELEVATOR, true));
        // 0.4초씩 세 구간. 구간별 정수 반올림(0초)이나 전체 초 절삭으로 판정하면 경계를 놓친다.
        assertThat(assess(path, at("2026-10-19T08:49:58.900")).anyCongested()).isTrue();
    }

    @Test
    void actualBoardingCountsEvenWithoutFloorChangeInstruction() {
        Path path = path(new int[]{1, 1}, edge(1, 1, 2, 30, EdgeType.ELEVATOR, true));
        ElevatorCongestion.Assessment result = assess(path, at("2026-10-19T08:55:00"));
        assertThat(result.anyCongested()).isTrue();
        assertThat(elevatorSteps(path, result)).isEmpty();
    }

    @Test
    void sharedElevatorWithoutComparableFloorsIsAssessed() {
        Path path = path(new int[]{0, 0},
                new EdgeRef(1, 1, 2, 12, EdgeType.ELEVATOR, true, true, Map.of(), 10L, true));
        ElevatorCongestion.Assessment result = assess(path, at("2026-10-19T08:55:00"));
        assertThat(elevatorSteps(path, result)).singleElement().satisfies(step -> {
            assertThat(step.meta().fromFloor()).isNull();
            assertThat(step.meta().toFloor()).isNull();
            assertThat(step.meta().congested()).isTrue();
        });
    }

    @Test
    void arrivalDateAndTimezoneComeFromSeoulInstant() {
        Path path = path(new int[]{1, 1, 2},
                edge(1, 1, 2, (9 * 3600 + 51 * 60) * 1.2, EdgeType.OUTDOOR_PATH, false),
                edge(2, 2, 3, 1, EdgeType.ELEVATOR, true));
        // 일요일 23:00 서울 출발 → 월요일 08:51 도착. 요청 요일이나 UTC 현지 시각으로 판정하지 않는다.
        assertThat(assess(path, Instant.parse("2026-10-18T14:00:00Z")).anyCongested()).isTrue();
        assertThat(assess(path, Instant.parse("2026-10-16T14:00:00Z")).anyCongested()).isFalse();
    }

    @Test
    void emptyPathHasNoBoardingOrCongestion() {
        ElevatorCongestion.Assessment result = ElevatorCongestion.assess(
                GraphSnapshot.empty(), List.of(), List.of(), at("2026-10-19T08:55:00"));
        assertThat(result.anyCongested()).isFalse();
        assertThat(result.boardings()).isEmpty();
        assertThat(result.mark(List.of())).isEmpty();
    }

    private static Instant at(String time) {
        return LocalDateTime.parse(time).atZone(SEOUL).toInstant();
    }

    private static ElevatorCongestion.Assessment assess(Path path, Instant departure) {
        return ElevatorCongestion.assess(path.graph(), path.nodes(), path.edges(), departure);
    }

    private static List<RouteStep> elevatorSteps(Path path, ElevatorCongestion.Assessment assessment) {
        return assessment.mark(StepExtractor.extract(path.graph(), path.nodes(), path.edges())).stream()
                .filter(step -> step.meta() != null && step.meta().transport() == EdgeType.ELEVATOR).toList();
    }

    private static Path path(int[] floors, EdgeRef... edges) {
        List<GraphNode> nodes = new ArrayList<>();
        nodes.add(node(100, 37.55, 126.92, 0, NodeType.SYMBOLIC, "T동"));
        for (int i = 0; i < floors.length; i++) {
            nodes.add(child(i + 1, 37.55 + i * 0.0001, 126.92, floors[i], NodeType.WAYPOINT, "N" + i, 100L));
        }
        return new Path(GraphSnapshot.of(nodes, List.of(edges)),
                IntStream.rangeClosed(1, floors.length).mapToObj(i -> (long) i).toList(),
                List.of(edges).stream().map(EdgeRef::edgeId).toList());
    }

    private record Path(GraphSnapshot graph, List<Long> nodes, List<Long> edges) {}
}
