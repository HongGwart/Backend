package com.honggwart.map.domain.routing.domain.instruction;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDateTime;
import java.util.List;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import com.honggwart.map.domain.graph.domain.EdgeType;

class ElevatorCongestionTest {

    /** 2026-10-05는 월요일, 2026-10-03·04는 토·일요일이다. */
    private static final LocalDateTime MONDAY_0845 = LocalDateTime.of(2026, 10, 5, 8, 45);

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
            "2026-10-09T08:55:00, true",
            "2026-10-03T08:55:00, false",
            "2026-10-04T08:55:00, false"
    })
    void congestionWindow(LocalDateTime time, boolean expected) {
        assertThat(ElevatorCongestion.isCongestedAt(time)).isEqualTo(expected);
    }

    @Test
    @DisplayName("엘리베이터 도착 예상 시각(출발 + 앞선 step 소요 시간)으로 판정한다")
    void judgesByArrivalTimeAtElevator() {
        // 8:45 출발, 엘리베이터까지 350초 → 8:50:50 도착이라 혼잡이다.
        List<RouteStep> steps = ElevatorCongestion.mark(List.of(
                step(StepType.DEPART, 350, null),
                step(StepType.FLOOR_CHANGE, 25, new RouteStep.FloorChangeMeta(1, 3, EdgeType.ELEVATOR)),
                step(StepType.ARRIVE, 0, null)), MONDAY_0845);

        assertThat(steps.get(1).meta().congested()).isTrue();
        assertThat(steps.get(1).meta().transport()).isEqualTo(EdgeType.ELEVATOR);
        assertThat(steps.get(1).meta().toFloor()).isEqualTo("3");
    }

    @Test
    @DisplayName("요청 시각이 혼잡이 아니어도 도착 전이면 혼잡이 아니다")
    void notCongestedWhenArrivingBeforeWindow() {
        // 8:45 출발, 엘리베이터까지 240초 → 8:49 도착이라 혼잡 전이다.
        List<RouteStep> steps = ElevatorCongestion.mark(List.of(
                step(StepType.DEPART, 240, null),
                step(StepType.FLOOR_CHANGE, 25, new RouteStep.FloorChangeMeta(1, 3, EdgeType.ELEVATOR))),
                MONDAY_0845);

        assertThat(steps.get(1).meta().congested()).isFalse();
    }

    @Test
    @DisplayName("계단은 혼잡 시간대에 지나도 표시하지 않는다")
    void stairsAreNeverMarked() {
        List<RouteStep> steps = ElevatorCongestion.mark(List.of(
                step(StepType.DEPART, 350, null),
                step(StepType.FLOOR_CHANGE, 25, new RouteStep.FloorChangeMeta(1, 3, EdgeType.STAIR))),
                MONDAY_0845);

        assertThat(steps.get(1).meta().congested()).isFalse();
    }

    @Test
    @DisplayName("엘리베이터마다 자기 도착 시각으로 따로 판정한다")
    void eachElevatorIsJudgedSeparately() {
        // 첫 엘리베이터는 8:46(혼잡 전), 두 번째는 8:46 + 25초 + 240초 = 8:50:25(혼잡)에 도착한다.
        List<RouteStep> steps = ElevatorCongestion.mark(List.of(
                step(StepType.DEPART, 60, null),
                step(StepType.FLOOR_CHANGE, 25, new RouteStep.FloorChangeMeta(1, 3, EdgeType.ELEVATOR)),
                step(StepType.EXIT_BUILDING, 240, null),
                step(StepType.FLOOR_CHANGE, 25, new RouteStep.FloorChangeMeta(1, 5, EdgeType.ELEVATOR))),
                MONDAY_0845);

        assertThat(steps.get(1).meta().congested()).isFalse();
        assertThat(steps.get(3).meta().congested()).isTrue();
    }

    private static RouteStep step(StepType type, long durationSeconds, RouteStep.FloorChangeMeta meta) {
        return new RouteStep(type, "", 37.55, 126.92, null, durationSeconds * 1.2, durationSeconds,
                new RouteStep.PolylineRange(0, 0),
                new RouteStep.StepContext(true, null, null, null, 0), meta, null, null);
    }
}
