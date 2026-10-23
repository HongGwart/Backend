package com.honggwart.map.domain.routing.domain.algorithm;

import java.util.Map;

import com.honggwart.map.domain.graph.domain.EdgeType;
import com.honggwart.map.domain.routing.domain.RoutingMode;

/**
 * 모드별 간선 가중치 배수 (ROUTING.md §2).
 *
 * <p>입력 비용은 평지 보행 거리 또는 TravelTimePolicy가 계산한 층 이동 시간 × 보행 속도이며,
 * 여기서 반환한 배수를 곱한 값이 탐색 비용이 된다.
 * <b>상수는 이 클래스 한 곳에서만 관리한다</b> — 튜닝 지점이 흩어지면 모드 동작을 바꿀 때
 * 어디를 고쳐야 하는지 알 수 없게 된다.
 *
 * <p>응답의 거리·시간에는 이 배수를 적용하지 않는다. 거리는 엘리베이터를 제외한 raw weight 합이고,
 * 시간은 TravelTimePolicy로 계산한다(API.md §2).
 */
public final class WeightPolicy {

    private static final Map<RoutingMode, Map<EdgeType, Double>> MULTIPLIERS = Map.of(
            RoutingMode.SHORTEST, Map.of(
                    EdgeType.CORRIDOR, 1.0,
                    EdgeType.OUTDOOR_PATH, 1.0,
                    EdgeType.STAIR, 1.2,
                    EdgeType.ELEVATOR, 1.0,
                    EdgeType.DOOR, 1.0),
            RoutingMode.INDOOR_PREFERRED, Map.of(
                    EdgeType.CORRIDOR, 1.0,
                    // 실외 보행로에 큰 배수를 걸어 실내 경로를 선호하게 만든다("비 회피").
                    EdgeType.OUTDOOR_PATH, 5.0,
                    EdgeType.STAIR, 1.2,
                    EdgeType.ELEVATOR, 1.0,
                    EdgeType.DOOR, 1.0),
            RoutingMode.STAIR_AVOIDANCE, Map.of(
                    EdgeType.CORRIDOR, 1.0,
                    EdgeType.OUTDOOR_PATH, 1.0,
                    EdgeType.STAIR, 8.0,
                    // 엘리베이터는 할인해 적극적으로 선택되게 한다.
                    EdgeType.ELEVATOR, 0.8,
                    EdgeType.DOOR, 1.0));

    private WeightPolicy() {
    }

    public static double multiplier(EdgeType edgeType, RoutingMode mode) {
        Double multiplier = MULTIPLIERS.get(mode).get(edgeType);
        if (multiplier == null) {
            // EdgeType에 값을 추가하고 표를 갱신하지 않으면 여기서 걸린다.
            // 조용히 1.0으로 넘기면 새 종류가 모든 모드에서 무가중으로 취급돼 버그가 숨는다.
            throw new IllegalStateException(
                    "가중치 배수가 정의되지 않았습니다: edgeType=%s, mode=%s".formatted(edgeType, mode));
        }
        return multiplier;
    }

    /** 탐색 비용 = 보행 거리 단위로 환산된 기본 비용 × 모드 배수. */
    public static double cost(double baseWeight, EdgeType edgeType, RoutingMode mode) {
        return baseWeight * multiplier(edgeType, mode);
    }
}
