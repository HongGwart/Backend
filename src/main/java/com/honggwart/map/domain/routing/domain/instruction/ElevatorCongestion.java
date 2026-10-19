package com.honggwart.map.domain.routing.domain.instruction;

import java.time.DayOfWeek;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

import com.honggwart.map.domain.graph.domain.EdgeType;

/**
 * 엘리베이터 혼잡 판정 (API.md §2).
 *
 * <p>실시간 데이터가 아니라 시간표 규칙이다. 수업이 정각에 시작하므로 평일 9시~18시의 각 정각
 * 10분 전부터 정각 직전까지({@code [HH:50, HH+1:00)}, 8:50~9:00 … 17:50~18:00)를 혼잡으로 본다.
 *
 * <p>판정은 요청 시각이 아니라 <b>그 엘리베이터에 도착할 예상 시각</b>으로 한다. 8:45에 출발해도
 * 엘리베이터까지 7분을 걸으면 8:52에 도착해 혼잡 시간에 걸리기 때문이다. 경로 탐색에는 반영하지
 * 않고 안내 정보로만 쓴다.
 */
public final class ElevatorCongestion {

    /** 혼잡 시간대가 시작하는 분. 이 분부터 다음 정각 직전까지가 혼잡이다. */
    private static final int CONGESTION_START_MINUTE = 50;

    /** 혼잡 구간이 들어 있는 시(hour)의 범위. 8시대(8:50~9:00)부터 17시대(17:50~18:00)까지다. */
    private static final int FIRST_HOUR = 8;
    private static final int LAST_HOUR = 17;

    private ElevatorCongestion() {
    }

    public static boolean isCongestedAt(LocalDateTime time) {
        DayOfWeek day = time.getDayOfWeek();
        if (day == DayOfWeek.SATURDAY || day == DayOfWeek.SUNDAY) {
            return false;
        }
        int hour = time.getHour();
        return hour >= FIRST_HOUR && hour <= LAST_HOUR && time.getMinute() >= CONGESTION_START_MINUTE;
    }

    /**
     * 엘리베이터 FLOOR_CHANGE step의 {@code meta.congested}를 채운다.
     *
     * <p>도착 예상 시각은 출발 시각에 그 step 앞 step들의 {@code durationSeconds} 합을 더한 값이다.
     * step은 경로를 빈틈없이 나누므로 이 합이 출발지에서 엘리베이터까지의 보행 시간이다.
     */
    public static List<RouteStep> mark(List<RouteStep> steps, LocalDateTime departure) {
        List<RouteStep> marked = new ArrayList<>(steps.size());
        long elapsedSeconds = 0;
        for (RouteStep step : steps) {
            RouteStep.FloorChangeMeta meta = step.meta();
            if (step.type() == StepType.FLOOR_CHANGE && meta != null && meta.transport() == EdgeType.ELEVATOR) {
                boolean congested = isCongestedAt(departure.plusSeconds(elapsedSeconds));
                step = step.withMeta(meta.withCongested(congested));
            }
            marked.add(step);
            elapsedSeconds += step.durationSeconds();
        }
        return List.copyOf(marked);
    }
}
