package com.honggwart.map.domain.routing.domain;

/**
 * 길찾기 모드 (ROUTING.md §1).
 *
 * <p><b>선언 순서가 곧 API 계약이다.</b> API.md §2 {@code routes[]}는 이 순서대로 후보를
 * 담으며, 이는 Figma {@code chip_option}의 배치 순서(최단 경로 / 비 회피 / 계단 회피)와 같다.
 * 클라이언트가 정렬하지 않아도 되도록 서버가 순서를 보장하므로 <b>순서를 바꾸면 안 된다.</b>
 */
public enum RoutingMode {

    /** 최단 경로. */
    SHORTEST,

    /** 비 회피 — 실외 보행로에 큰 배수를 걸어 실내 경로를 선호한다. */
    INDOOR_PREFERRED,

    /** 계단 회피 — 계단에 큰 배수를, 엘리베이터에 할인을 적용한다. */
    STAIR_AVOIDANCE
}
