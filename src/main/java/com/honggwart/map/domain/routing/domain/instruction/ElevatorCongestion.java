package com.honggwart.map.domain.routing.domain.instruction;

import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import com.honggwart.map.domain.graph.domain.EdgeType;
import com.honggwart.map.domain.routing.domain.TravelTimePolicy;
import com.honggwart.map.domain.routing.domain.graph.GraphSnapshot;
import com.honggwart.map.domain.routing.domain.graph.Traversal;

/** 선택된 경로의 안내용 혼잡 정보. 탐색 비용이나 이동 시간에는 영향을 주지 않는다. */
public final class ElevatorCongestion {

    private static final ZoneId CAMPUS_ZONE = ZoneId.of("Asia/Seoul");

    private ElevatorCongestion() {}

    /** 서울 현지 시각의 월~금 [08:50,09:00) ... [17:50,18:00). 공휴일은 따로 제외하지 않는다. */
    public static boolean isCongestedAt(LocalDateTime time) {
        DayOfWeek day = time.getDayOfWeek();
        return day != DayOfWeek.SATURDAY && day != DayOfWeek.SUNDAY
                && time.getHour() >= 8 && time.getHour() <= 17 && time.getMinute() >= 50;
    }

    /**
     * 실제 탑승 시작마다 판정한다. 같은 탑승의 층별 간선은 한 번만 평가한다.
     * 이전 보행·계단·엘리베이터 시간을 반올림 전에 누적하므로 안내 단계 분할에 영향을 받지 않는다.
     * 현재 탑승의 대기·문 개폐·이동 시간은 도착 시각에 더하지 않는다.
     */
    public static Assessment assess(GraphSnapshot graph, List<Long> nodePath, List<Long> edgePath,
                                     Instant departure) {
        Map<Integer, Boolean> boardings = new HashMap<>();
        double elapsedSeconds = 0;
        Traversal previous = null;
        for (int i = 0; i < edgePath.size(); i++) {
            Traversal current = Traversal.of(graph, graph.edge(edgePath.get(i)),
                    nodePath.get(i), nodePath.get(i + 1));
            if (current.edge().edgeType() == EdgeType.ELEVATOR
                    && (previous == null || !previous.sameTransportRun(current))) {
                LocalDateTime arrival = departure.plusNanos(Math.round(elapsedSeconds * 1_000_000_000d))
                        .atZone(CAMPUS_ZONE).toLocalDateTime();
                boardings.put(i, isCongestedAt(arrival));
            }
            elapsedSeconds += TravelTimePolicy.seconds(previous, current);
            previous = current;
        }
        return new Assessment(boardings);
    }

    /** 키는 탑승 시작의 경로 노드 인덱스. FLOOR_CHANGE가 생략되는 구간도 요약 판정에는 포함한다. */
    public record Assessment(Map<Integer, Boolean> boardings) {
        public Assessment {
            boardings = Map.copyOf(boardings);
        }

        public boolean anyCongested() {
            return boardings.containsValue(true);
        }

        public List<RouteStep> mark(List<RouteStep> steps) {
            return steps.stream().map(step -> {
                if (step.type() != StepType.FLOOR_CHANGE || step.meta() == null
                        || step.meta().transport() != EdgeType.ELEVATOR) {
                    return step;
                }
                boolean congested = Objects.requireNonNull(boardings.get(step.polylineRange().start()),
                        "Elevator step must start at a boarding in the selected path");
                return step.withMeta(step.meta().withCongested(congested));
            }).toList();
        }
    }
}
