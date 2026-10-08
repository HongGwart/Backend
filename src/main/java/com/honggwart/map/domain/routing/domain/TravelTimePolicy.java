package com.honggwart.map.domain.routing.domain;

import java.util.List;

import com.honggwart.map.domain.graph.domain.EdgeType;
import com.honggwart.map.domain.routing.domain.graph.GraphSnapshot;
import com.honggwart.map.domain.routing.domain.graph.Traversal;

/** 모드 배수 적용 전 예상 이동 시간. 엘리베이터의 고정 비용은 연속 탑승마다 한 번만 더한다. */
public final class TravelTimePolicy {
    public static final double WALKING_SPEED_MPS = 1.2;
    private static final double ELEVATOR_WAIT_SECONDS = 30;
    private static final double ELEVATOR_DOOR_SECONDS = 5;
    private static final double ELEVATOR_SECONDS_PER_FLOOR = 4;
    private static final double STAIR_SECONDS_PER_FLOOR = 16;

    private TravelTimePolicy() {}

    public static double seconds(Traversal previous, Traversal current) {
        if (!current.edge().isVerticalTransport()) {
            return current.edge().weight() / WALKING_SPEED_MPS;
        }
        double movement = current.edge().weight() / WALKING_SPEED_MPS;
        if (!current.shared() && current.from().floor() != null && current.to().floor() != null) {
            long floors = Math.abs((long) current.to().floorOrder() - current.from().floorOrder());
            // 옥외 계단처럼 양 끝의 층 순서값이 같은 계단은 거리 기반 시간을 유지한다.
            if (floors > 0 || current.edge().edgeType() == EdgeType.ELEVATOR) {
                movement = floors * (current.edge().edgeType() == EdgeType.STAIR
                        ? STAIR_SECONDS_PER_FLOOR : ELEVATOR_SECONDS_PER_FLOOR);
            }
        }
        // 공용 구간은 층/높이를 추론하지 않고 기존 거리 기반 이동 시간을 사용한다.
        if (current.edge().edgeType() == EdgeType.STAIR) {
            return movement;
        }
        boolean boarding = previous == null || !previous.sameTransportRun(current);
        return movement + (boarding ? ELEVATOR_WAIT_SECONDS + 2 * ELEVATOR_DOOR_SECONDS : 0);
    }

    /** 기존 보행 거리 기반 탐색과 단위를 맞춘 비용. 응답의 보행 거리에 더하지 않는다. */
    public static double costWeight(Traversal previous, Traversal current) {
        return current.edge().isVerticalTransport()
                ? seconds(previous, current) * WALKING_SPEED_MPS : current.edge().weight();
    }

    /** 경로 노드 인덱스 [start, end]의 시간. 구간 밖 직전 간선까지 확인해 중복 탑승 비용을 막는다. */
    public static double seconds(GraphSnapshot graph, List<Long> nodePath, List<Long> edgePath,
                                 int start, int end) {
        Traversal previous = start == 0 ? null : traversal(graph, nodePath, edgePath, start - 1);
        double seconds = 0;
        for (int i = start; i < end; i++) {
            Traversal current = traversal(graph, nodePath, edgePath, i);
            seconds += seconds(previous, current);
            previous = current;
        }
        return seconds;
    }

    private static Traversal traversal(GraphSnapshot graph, List<Long> nodePath, List<Long> edgePath, int i) {
        return Traversal.of(graph, graph.edge(edgePath.get(i)), nodePath.get(i), nodePath.get(i + 1));
    }
}
