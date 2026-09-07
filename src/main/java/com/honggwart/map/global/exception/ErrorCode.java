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

    // Node
    NODE_NOT_FOUND(NOT_FOUND, "노드를 찾을 수 없습니다"),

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
