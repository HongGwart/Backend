package com.honggwart.map.domain.routing.domain.instruction;

import com.honggwart.map.domain.graph.domain.EdgeType;

/**
 * 사용자 안내 step 하나 (ROUTING.md §5 · API.md §2).
 *
 * @param polylineRange 이 step이 덮는 polyline 인덱스 구간 {@code [start, end]}.
 *                      직진 구간 안의 노드가 몇 개든 step은 하나이며, 곡선은 이 구간에 흡수된다.
 */
public record RouteStep(
        StepType type,
        String instruction,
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
            Integer floor
    ) {
    }

    /** FLOOR_CHANGE 전용 메타. {@code transport}는 해당 구간 간선의 {@code edge_type}에서 도출한다. */
    public record FloorChangeMeta(int fromFloor, int toFloor, EdgeType transport) {
    }

    /** step이 참조하는 랜드마크 POI. */
    public record Landmark(Long nodeId, String name, double lat, double lng) {
    }
}
