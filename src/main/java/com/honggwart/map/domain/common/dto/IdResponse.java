package com.honggwart.map.domain.common.dto;

/**
 * 생성·수정 결과로 식별자만 돌려주는 공통 응답.
 *
 * <p>노드·간선·시설 세 도메인이 같은 형태를 쓰므로 도메인마다 복제하는 대신 여기 둔다.
 */
public record IdResponse(long id) {
}
