package com.honggwart.map.domain.node.domain;

/**
 * 노드 종류 (DATA_MODEL.md §3 — 6개 고정).
 *
 * <p>세부 속성({@code isStair}, {@code isElevator}, {@code isPrimary}, {@code landmark},
 * {@code accessibility} 등)은 이 enum이 아니라 {@code Node.properties} JSONB로 표현한다.
 * 종류를 늘리는 대신 속성으로 밀어내는 것이 이 모델의 확장 전략이다.
 */
public enum NodeType {

    /** 곡선 표현용 경유점. 검색 대상이 아니다. */
    WAYPOINT,

    /** 경로가 갈라지는 분기점. 검색 대상이 아니다. */
    JUNCTION,

    /** 건물 출입구. {@code parent_node_id}가 건물을, {@code properties.isPrimary}가 대표 입구 여부를 나타낸다. */
    ENTRANCE,

    /** 계단·엘리베이터가 공유하는 층별 연결점 (DATA_MODEL.md §3.1). */
    VERTICAL_LINK,

    /** 강의실·편의시설 등 실제 목적지. */
    POI,

    /**
     * 다른 노드를 포함하는 상징 노드(건물 등).
     *
     * <p><b>그래프에 적재되지 않는 유일한 타입이다.</b> 적재하면 정문 → 건물 → 후문처럼
     * 상징 노드를 관통하는 0비용 가짜 경로가 생긴다(ROUTING.md §3).
     */
    SYMBOLIC
}
