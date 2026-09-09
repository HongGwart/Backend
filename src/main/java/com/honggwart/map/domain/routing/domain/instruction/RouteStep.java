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
 *                      직진 구간 안의 노드가 몇 개든 step은 하나이며, 곡선은 이 구간에 흡수된다.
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

    /** {@code [start, end]} — 끝 인덱스는 다음 step의 시작 인덱스와 공유된다. */
    public record PolylineRange(int start, int end) {
    }

    /**
     * 이 step 동안 화면에 표시할 지도 (API.md §2).
     *
     * <p>{@code indoor=false}면 실외 기본 지도, {@code true}면 {@code buildingNodeId}의
     * {@code floor} 평면도를 오버레이한다. 평면도 에셋은 클라이언트 책임이고 백엔드는 키만 준다.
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

    /** FLOOR_CHANGE 전용 메타. {@code transport}는 해당 구간 간선의 {@code edge_type}에서 도출한다. */
    public record FloorChangeMeta(String fromFloor, String toFloor,
                                  int fromFloorOrder, int toFloorOrder, EdgeType transport) {
        public FloorChangeMeta(int fromFloor, int toFloor, EdgeType transport) {
            this(Integer.toString(fromFloor), Integer.toString(toFloor), fromFloor, toFloor, transport);
        }
    }

    /** step이 참조하는 랜드마크 POI. */
    public record Landmark(Long nodeId, String name, double lat, double lng) {
    }
}
