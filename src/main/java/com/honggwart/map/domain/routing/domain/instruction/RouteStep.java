package com.honggwart.map.domain.routing.domain.instruction;

import com.honggwart.map.domain.graph.domain.EdgeType;

/**
 * 사용자 안내 step 하나 (ROUTING.md §5 · API.md §2).
 *
 * @param lat           이 step이 시작하는 지점. {@code polyline[polylineRange.start]}와 같은 점을
 *                      중복해서 싣는다 — 안내 목록만 그릴 때 polyline을 역참조하지 않게 하기 위함이다
 *                      (Naver {@code steps[].lat/lng} 대응).
 * @param bearing       이 step의 첫 구간 진행 방위(정북 0, 시계 방향, [0,360)). 턴 화살표 회전과
 *                      지도 heading 정렬용이다(Naver {@code eye}/{@code lookAt} 대응).
 *                      <b>수직 이동 step과 출발지 = 목적지일 때는 null</b>이다 — 수평 방위가 정의되지
 *                      않는데 0.0으로 채우면 "정북"이라는 틀린 신호가 되기 때문이다.
 * @param polylineRange 이 step이 덮는 polyline 인덱스 구간 {@code [start, end]}.
 *                      출발·도착·회전·건물 출입 이벤트는 {@code [i, i]}이고 거리·시간이 0이다.
 *                      실제 이동은 WALK/FLOOR_CHANGE가 담으며 보행 곡선은 WALK 구간에 흡수된다.
 */
public record RouteStep(
        StepType type,
        String instruction,
        double lat,
        double lng,
        Double bearing,
        double distanceMeters,
        long durationSeconds,
        PolylineRange polylineRange,
        StepContext context,
        FloorChangeMeta meta,
        String road,
        Landmark landmark
) {

    public RouteStep withMeta(FloorChangeMeta meta) {
        return new RouteStep(type, instruction, lat, lng, bearing, distanceMeters, durationSeconds,
                polylineRange, context, meta, road, landmark);
    }

    /** {@code [start, end]} — 끝 인덱스는 다음 step의 시작 인덱스와 공유된다. */
    public record PolylineRange(int start, int end) {
    }

    /**
     * 이 step 동안 화면에 표시할 지도 (API.md §2).
     *
     * <p>{@code indoor}는 실제 간선의 실내 여부다. 건물에 속한 실내 구간만
     * {@code buildingNodeId}/{@code floor} 평면도를 지정한다. 실내 공용 통로도 건물·층은
     * null일 수 있다. {@code floor == null}일 때 {@code floorOrder == 0}은 미지정 값이며
     * 실제 0층이나 공용 경로의 물리적 높이를 뜻하지 않는다.
     */
    public record StepContext(
            boolean indoor,
            Long buildingNodeId,
            String buildingName,
            String floor,
            int floorOrder
    ) {
        public StepContext(boolean indoor, Long buildingNodeId, String buildingName, Integer floor) {
            this(indoor, buildingNodeId, buildingName,
                    floor == null ? null : floor.toString(), floor == null ? 0 : floor);
        }
    }

    /**
     * FLOOR_CHANGE 전용 메타. 공용 계단·엘리베이터처럼 건물 층을 비교할 수 없으면
     * 두 층은 null, 순서는 0이며 이동 수단만 안내한다.
     *
     * @param congested 엘리베이터 도착 예상 시각이 혼잡 시간대인지 ({@link ElevatorCongestion}).
     *                  엘리베이터의 도착 시각으로 RouteService가 채운다. 계단이면 null이다.
     */
    public record FloorChangeMeta(String fromFloor, String toFloor,
                                  int fromFloorOrder, int toFloorOrder, EdgeType transport,
                                  Boolean congested) {
        public FloorChangeMeta(String fromFloor, String toFloor,
                               int fromFloorOrder, int toFloorOrder, EdgeType transport) {
            this(fromFloor, toFloor, fromFloorOrder, toFloorOrder, transport, null);
        }

        public FloorChangeMeta(int fromFloor, int toFloor, EdgeType transport) {
            this(Integer.toString(fromFloor), Integer.toString(toFloor), fromFloor, toFloor, transport);
        }

        public FloorChangeMeta withCongested(boolean congested) {
            return new FloorChangeMeta(fromFloor, toFloor, fromFloorOrder, toFloorOrder, transport, congested);
        }
    }

    /** step이 참조하는 랜드마크 POI. */
    public record Landmark(Long nodeId, String name, double lat, double lng) {
    }
}
