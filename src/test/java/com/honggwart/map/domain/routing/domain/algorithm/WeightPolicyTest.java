package com.honggwart.map.domain.routing.domain.algorithm;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import com.honggwart.map.domain.graph.domain.EdgeType;
import com.honggwart.map.domain.routing.domain.RoutingMode;

/**
 * ROUTING.md §2 가중치 표를 그대로 고정한다.
 *
 * <p>표의 숫자가 바뀌면 모드의 성격이 바뀌므로(예: 비 회피가 더 이상 실내를 선호하지 않게 됨)
 * 값 하나하나를 명시적으로 못박는다.
 */
class WeightPolicyTest {

    @Nested
    @DisplayName("ROUTING.md §2 배수 표")
    class MultiplierTable {

        @Test
        @DisplayName("SHORTEST: 계단만 1.2, 나머지는 1.0")
        void shortest() {
            assertThat(WeightPolicy.multiplier(EdgeType.CORRIDOR, RoutingMode.SHORTEST)).isEqualTo(1.0);
            assertThat(WeightPolicy.multiplier(EdgeType.OUTDOOR_PATH, RoutingMode.SHORTEST)).isEqualTo(1.0);
            assertThat(WeightPolicy.multiplier(EdgeType.STAIR, RoutingMode.SHORTEST)).isEqualTo(1.2);
            assertThat(WeightPolicy.multiplier(EdgeType.ELEVATOR, RoutingMode.SHORTEST)).isEqualTo(1.0);
            assertThat(WeightPolicy.multiplier(EdgeType.DOOR, RoutingMode.SHORTEST)).isEqualTo(1.0);
        }

        @Test
        @DisplayName("INDOOR_PREFERRED: 실외 보행로만 5.0")
        void indoorPreferred() {
            assertThat(WeightPolicy.multiplier(EdgeType.CORRIDOR, RoutingMode.INDOOR_PREFERRED)).isEqualTo(1.0);
            assertThat(WeightPolicy.multiplier(EdgeType.OUTDOOR_PATH, RoutingMode.INDOOR_PREFERRED)).isEqualTo(5.0);
            assertThat(WeightPolicy.multiplier(EdgeType.STAIR, RoutingMode.INDOOR_PREFERRED)).isEqualTo(1.2);
            assertThat(WeightPolicy.multiplier(EdgeType.ELEVATOR, RoutingMode.INDOOR_PREFERRED)).isEqualTo(1.0);
            assertThat(WeightPolicy.multiplier(EdgeType.DOOR, RoutingMode.INDOOR_PREFERRED)).isEqualTo(1.0);
        }

        @Test
        @DisplayName("STAIR_AVOIDANCE: 계단 8.0, 엘리베이터 0.8")
        void stairAvoidance() {
            assertThat(WeightPolicy.multiplier(EdgeType.CORRIDOR, RoutingMode.STAIR_AVOIDANCE)).isEqualTo(1.0);
            assertThat(WeightPolicy.multiplier(EdgeType.OUTDOOR_PATH, RoutingMode.STAIR_AVOIDANCE)).isEqualTo(1.0);
            assertThat(WeightPolicy.multiplier(EdgeType.STAIR, RoutingMode.STAIR_AVOIDANCE)).isEqualTo(8.0);
            assertThat(WeightPolicy.multiplier(EdgeType.ELEVATOR, RoutingMode.STAIR_AVOIDANCE)).isEqualTo(0.8);
            assertThat(WeightPolicy.multiplier(EdgeType.DOOR, RoutingMode.STAIR_AVOIDANCE)).isEqualTo(1.0);
        }
    }

    @ParameterizedTest
    @EnumSource(RoutingMode.class)
    @DisplayName("모든 모드가 모든 EdgeType에 대해 배수를 정의한다")
    void everyModeCoversEveryEdgeType(RoutingMode mode) {
        // EdgeType을 추가하고 표를 갱신하지 않으면 여기서 걸린다.
        for (EdgeType edgeType : EdgeType.values()) {
            assertThat(WeightPolicy.multiplier(edgeType, mode)).isPositive();
        }
    }

    @Test
    @DisplayName("cost는 raw weight에 배수를 곱한다")
    void costAppliesMultiplier() {
        assertThat(WeightPolicy.cost(10.0, EdgeType.OUTDOOR_PATH, RoutingMode.INDOOR_PREFERRED)).isEqualTo(50.0);
        assertThat(WeightPolicy.cost(10.0, EdgeType.STAIR, RoutingMode.STAIR_AVOIDANCE)).isEqualTo(80.0);
        assertThat(WeightPolicy.cost(10.0, EdgeType.ELEVATOR, RoutingMode.STAIR_AVOIDANCE)).isEqualTo(8.0);
    }

    @Test
    @DisplayName("모드 차이는 배수에서만 발생한다 — CORRIDOR·DOOR는 세 모드 모두 동일")
    void neutralEdgeTypesAreIdenticalAcrossModes() {
        for (EdgeType neutral : new EdgeType[]{EdgeType.CORRIDOR, EdgeType.DOOR}) {
            assertThat(WeightPolicy.multiplier(neutral, RoutingMode.SHORTEST))
                    .isEqualTo(WeightPolicy.multiplier(neutral, RoutingMode.INDOOR_PREFERRED))
                    .isEqualTo(WeightPolicy.multiplier(neutral, RoutingMode.STAIR_AVOIDANCE));
        }
    }
}
