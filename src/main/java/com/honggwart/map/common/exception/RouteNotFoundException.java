package com.honggwart.map.common.exception;

/**
 * 요청한 두 노드 사이에 <b>어떤 모드로도</b> 경로가 없을 때 (API.md §2 에러).
 *
 * <p>일부 모드만 실패한 경우는 여기 해당하지 않는다 — 그때는 200이며 성립한 후보만 담긴다.
 */
public class RouteNotFoundException extends RuntimeException {

    public RouteNotFoundException(long fromNodeId, long toNodeId) {
        super("경로를 찾을 수 없습니다: %d → %d".formatted(fromNodeId, toNodeId));
    }
}
