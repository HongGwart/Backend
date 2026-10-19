package com.honggwart.map.domain.routing.domain;

import java.util.List;

import com.honggwart.map.domain.routing.domain.instruction.RouteStep;

/**
 * 경로 후보 하나 (ROUTING.md §7 · API.md §2 {@code routes[]}의 한 원소).
 *
 * <p>각 후보는 자신을 만든 {@link #mode}를 보유한다. <b>동일한 경로가 나와도 병합하지 않는다</b> —
 * 클라이언트가 후보마다 모드 라벨을 붙여야 하므로 병합하면 화면을 그릴 수 없다.
 */
public record RouteResult(
        RoutingMode mode,
        Summary summary,
        Endpoint from,
        Endpoint to,
        List<PolylinePoint> polyline,
        List<RouteStep> steps
) {

    /**
     * @param distanceMeters  <b>가중치 적용 전</b> raw weight(미터) 합. 모드 배수는 탐색에만 쓰이고
     *                        사용자에게 보이는 거리에는 반영되지 않는다(API.md §2).
     * @param floorChanges    FLOOR_CHANGE step 수. 간선 수가 아니라 안내 횟수다 — 1층에서 5층까지
     *                        계단으로 올라가는 것은 사용자에게 "한 번의 층 이동"이기 때문이다.
     * @param indoorPercent   전체 거리 중 실내 간선({@code is_indoor}) 거리의 비율(%)을 반올림한 값.
     *                        거리가 0이면(출발지 = 목적지) 0이다.
     * @param elevatorCongested 경로의 엘리베이터 중 하나라도 도착 예상 시각이 혼잡 시간대이면 true
     *                        ({@link com.honggwart.map.domain.routing.domain.instruction.ElevatorCongestion}).
     */
    public record Summary(
            double distanceMeters,
            long durationSeconds,
            int floorChanges,
            int indoorPercent,
            boolean elevatorCongested,
            Bound bound,
            Features features
    ) {
    }

    /** 경로 전체 바운딩 박스. 클라이언트 지도 auto-fit용. */
    public record Bound(double minLat, double minLng, double maxLat, double maxLng) {
    }

    /**
     * 경로가 통과한 시설 횟수 — {@code EdgeType}에서 집계한 <b>간선 통과 수</b>다.
     *
     * <p>{@code doors}는 실내외 경계 통과 횟수가 아니다. {@code steps[]}의 ENTER/EXIT_BUILDING도
     * 실내외 전환뿐 아니라 건물과 공용 실내 통로 사이 경계를 나타낸다. 따라서 실내외 여부는
     * 각 step의 context.indoor를 확인하며, 경계 횟수나 DOOR 타입으로 추론하지 않는다.
     */
    public record Features(int stairs, int elevators, int doors, int crosswalks) {
    }

    /**
     * @param nodeId        사용자가 검색·지정한 노드
     * @param name          {@code nodeId} 노드의 표시명. 마커 라벨용.
     * @param lat           {@code nodeId} 노드의 좌표. <b>{@code usedNodeId}가 아니라 검색 노드
     *                      기준</b>이다 — 사용자가 고른 것은 "공학관"이지 자동 선택된 "정문"이 아니고,
     *                      출입구 좌표는 이미 {@code polyline}의 양 끝에 있어 중복이기 때문이다.
     * @param usedNodeId    실제로 경로가 출발/도착한 노드. 검색 노드가 SYMBOLIC이면 그 자손 ENTRANCE 중 하나다.
     * @param entranceName  {@code usedNodeId} 노드의 이름. 출입구가 아니면 null.
     * @param multiEntrance 검색 노드가 ENTRANCE 자손을 2개 이상 가질 때 true (클라 UI 힌트).
     */
    public record Endpoint(long nodeId, String name, double lat, double lng,
                           long usedNodeId, String entranceName, boolean multiEntrance) {
    }

    /** {@code indoor}는 저장되지 않는 파생 필드 — 자신에서 출발하는 간선의 실내 여부다(ROUTING.md §5). */
    public record PolylinePoint(double lat, double lng, String floor, int floorOrder, boolean indoor) {
        public PolylinePoint(double lat, double lng, int floor, boolean indoor) {
            this(lat, lng, Integer.toString(floor), floor, indoor);
        }
    }
}
