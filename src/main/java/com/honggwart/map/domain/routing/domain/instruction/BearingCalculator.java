package com.honggwart.map.domain.routing.domain.instruction;

import com.honggwart.map.domain.routing.domain.graph.GraphNode;

/**
 * 두 좌표 사이의 초기 방위각 계산 (ROUTING.md §5).
 *
 * <p>단순 좌표 차이가 아니라 구면 기준으로 계산한다. 경도 1도의 실제 거리는 위도에 따라
 * 달라지므로(위도 37.55에서는 위도 1도의 약 79%), 평면처럼 다루면 동서 방향 성분이 과대평가돼
 * 회전 판정이 틀어진다. 캠퍼스 규모에서도 45° 임계값 근처에서는 이 차이가 판정을 뒤집는다.
 */
public final class BearingCalculator {

    private BearingCalculator() {
    }

    /**
     * {@code from}에서 {@code to}를 향하는 초기 방위각(도). 정북이 0이고 시계 방향으로 증가한다.
     *
     * @return [0, 360)
     */
    public static double bearing(double fromLat, double fromLng, double toLat, double toLng) {
        double phi1 = Math.toRadians(fromLat);
        double phi2 = Math.toRadians(toLat);
        double deltaLambda = Math.toRadians(toLng - fromLng);

        double y = Math.sin(deltaLambda) * Math.cos(phi2);
        double x = Math.cos(phi1) * Math.sin(phi2) - Math.sin(phi1) * Math.cos(phi2) * Math.cos(deltaLambda);

        double degrees = Math.toDegrees(Math.atan2(y, x));
        return (degrees % 360 + 360) % 360;
    }

    public static double bearing(GraphNode from, GraphNode to) {
        return bearing(from.lat(), from.lng(), to.lat(), to.lng());
    }

    /**
     * 두 방위각의 차이를 {@code (-180, 180]}으로 정규화한다.
     *
     * <p>양수면 우회전, 음수면 좌회전이다. 이 정규화가 없으면 350° → 10°처럼 북쪽을 가로지르는
     * 진행이 -340°(급좌회전)로 읽혀 반대 방향 지시가 나간다.
     */
    public static double normalizeDelta(double fromBearing, double toBearing) {
        double delta = (toBearing - fromBearing) % 360;
        if (delta <= -180) {
            delta += 360;
        } else if (delta > 180) {
            delta -= 360;
        }
        return delta;
    }

    /** 노드 {@code b}에서의 진행 방향 변화량. 진입(a→b)과 진출(b→c) 방위각의 차. */
    public static double turnDelta(GraphNode a, GraphNode b, GraphNode c) {
        return normalizeDelta(bearing(a, b), bearing(b, c));
    }
}
