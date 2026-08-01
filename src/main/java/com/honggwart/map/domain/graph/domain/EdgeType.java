package com.honggwart.map.domain.graph.domain;

/**
 * 간선 종류 = <b>이동 수단</b> (DATA_MODEL.md §3).
 *
 * <p>실내/실외 여부는 이 enum이 <b>아니라</b> {@code Edge.isIndoor}가 가진다. 둘은 서로 직교하는
 * 개념이다 — {@code edge_type}은 이동 수단이고 {@code is_indoor}는 환경이라, 옥외 계단이나
 * 건물 사이 실외 통로처럼 {@code STAIR}·{@code DOOR}이면서 실외인 조합이 실제로 존재한다.
 * 따라서 타입만으로 실내 여부를 추론하면 안 된다(DATA_MODEL.md §2 결정 기록).
 */
public enum EdgeType {

    /** 건물 내부 복도. */
    CORRIDOR,

    /** 실외 보행로. */
    OUTDOOR_PATH,

    /** 계단. */
    STAIR,

    /** 엘리베이터. 여러 층을 직접 잇는 간선으로 모델링한다(DATA_MODEL.md §3.1). */
    ELEVATOR,

    /** 출입문. */
    DOOR
}
