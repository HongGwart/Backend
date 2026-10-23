package com.honggwart.map.domain.routing.domain.instruction;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 동서남북 4방향 방위각이 ±1° 이내인지 검증한다 (ROUTING.md "검증 &gt; BearingCalculatorTest").
 */
class BearingCalculatorTest {

    private static final double BASE_LAT = 37.5517;
    private static final double BASE_LNG = 126.9250;
    private static final double TOLERANCE = 1.0;

    @Test
    @DisplayName("북 = 0°")
    void north() {
        assertThat(BearingCalculator.bearing(BASE_LAT, BASE_LNG, BASE_LAT + 0.001, BASE_LNG))
                .isEqualTo(0.0, within(TOLERANCE));
    }

    @Test
    @DisplayName("동 = 90°")
    void east() {
        assertThat(BearingCalculator.bearing(BASE_LAT, BASE_LNG, BASE_LAT, BASE_LNG + 0.001))
                .isEqualTo(90.0, within(TOLERANCE));
    }

    @Test
    @DisplayName("남 = 180°")
    void south() {
        assertThat(BearingCalculator.bearing(BASE_LAT, BASE_LNG, BASE_LAT - 0.001, BASE_LNG))
                .isEqualTo(180.0, within(TOLERANCE));
    }

    @Test
    @DisplayName("서 = 270°")
    void west() {
        assertThat(BearingCalculator.bearing(BASE_LAT, BASE_LNG, BASE_LAT, BASE_LNG - 0.001))
                .isEqualTo(270.0, within(TOLERANCE));
    }

    @Test
    @DisplayName("델타는 (-180, 180]으로 정규화된다 — 양수 우회전, 음수 좌회전")
    void normalizesDelta() {
        assertThat(BearingCalculator.normalizeDelta(0, 90)).isEqualTo(90.0);
        assertThat(BearingCalculator.normalizeDelta(90, 0)).isEqualTo(-90.0);
        assertThat(BearingCalculator.normalizeDelta(0, 180)).isEqualTo(180.0);
    }

    @Test
    @DisplayName("북쪽을 가로지르는 진행이 급회전으로 오독되지 않는다")
    void handlesWrapAroundNorth() {
        // 350° → 10°는 우회전 20°다. 정규화가 없으면 -340°(급좌회전)로 읽힌다.
        assertThat(BearingCalculator.normalizeDelta(350, 10)).isEqualTo(20.0, within(1e-9));
        assertThat(BearingCalculator.normalizeDelta(10, 350)).isEqualTo(-20.0, within(1e-9));
    }

    @Test
    @DisplayName("위도 보정이 적용된다 — 같은 도(度) 차이라도 경도 쪽이 짧다")
    void appliesLatitudeCorrection() {
        // 위도 37.55에서 경도 1도는 위도 1도의 약 79%다. 평면으로 다루면 정확히 45°가 나오지만,
        // 구면 기준으로는 동쪽 성분이 줄어 45°보다 크다(더 북쪽에 가깝다).
        double bearing = BearingCalculator.bearing(BASE_LAT, BASE_LNG, BASE_LAT + 0.001, BASE_LNG + 0.001);
        assertThat(bearing).isLessThan(45.0);
        assertThat(bearing).isGreaterThan(35.0);
    }
}
