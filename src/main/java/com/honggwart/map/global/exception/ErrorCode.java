package com.honggwart.map.global.exception;

import static org.springframework.http.HttpStatus.*;

import org.springframework.http.HttpStatus;

/**
 * API가 내보내는 오류 코드의 단일 출처 (API.md §4).
 *
 * <p>enum 이름이 그대로 응답의 {@code error.code}가 된다 — 이름을 바꾸면 클라이언트 계약이
 * 깨지므로 추가는 자유롭되 개명은 신중해야 한다.
 */
public enum ErrorCode {

    // 공통
    INTERNAL_ERROR(INTERNAL_SERVER_ERROR, "서버 오류가 발생했습니다"),
    INVALID_PARAMETER(BAD_REQUEST, "요청 값이 올바르지 않습니다"),
    UNAUTHORIZED(org.springframework.http.HttpStatus.UNAUTHORIZED, "관리자 API 키가 올바르지 않습니다"),
    LAYER_NOT_FOUND(NOT_FOUND, "레이어를 찾을 수 없습니다"),
    LAYER_CONFLICT(CONFLICT, "레이어가 다른 작업자에 의해 변경되었습니다"),
    LAYER_VALIDATION(org.springframework.http.HttpStatus.UNPROCESSABLE_ENTITY, "GeoJSON을 저장할 수 없습니다"),
    MANAGED_BY_LAYER(CONFLICT, "레이어가 관리하는 리소스는 레이어 스냅샷 API로 수정해야 합니다"),

    // Node
    NODE_NOT_FOUND(NOT_FOUND, "노드를 찾을 수 없습니다"),
    BUILDING_NOT_FOUND(NOT_FOUND, "등록된 건물을 찾을 수 없습니다"),
    PLACE_INFO_CONFLICT(CONFLICT, "장소 콘텐츠의 소속 또는 분류가 충돌합니다"),

    PLACE_NOT_FOUND(NOT_FOUND, "장소를 찾을 수 없습니다"),
    PLACE_INACTIVE(CONFLICT, "보관된 장소는 경로 조회에 사용할 수 없습니다"),
    PLACE_CONFLICT(CONFLICT, "장소 소속 또는 수정 버전이 충돌합니다"),

    // Photo storage
    STORAGE_PRESIGN_FAILED(INTERNAL_SERVER_ERROR, "사진 조회 URL을 생성할 수 없습니다"),

    // Routing
    ROUTE_NOT_FOUND(NOT_FOUND, "경로를 찾을 수 없습니다"),
    ;

    private final HttpStatus status;
    private final String message;

    ErrorCode(HttpStatus status, String message) {
        this.status = status;
        this.message = message;
    }

    public HttpStatus getStatus() {
        return status;
    }

    public String getMessage() {
        return message;
    }
}
