package com.honggwart.map.global.exception;

/**
 * 모든 4xx·5xx 응답의 공통 형태 (API.md §4).
 *
 * <pre>{ "error": { "code": "...", "message": "..." } }</pre>
 */
public record ErrorResponse(ErrorBody error) {

    public record ErrorBody(String code, String message) {
    }

    public static ErrorResponse of(String code, String message) {
        return new ErrorResponse(new ErrorBody(code, message));
    }

    public static ErrorResponse of(ErrorCode errorCode) {
        return of(errorCode.name(), errorCode.getMessage());
    }

    public static ErrorResponse of(ErrorCode errorCode, String message) {
        return of(errorCode.name(), message);
    }
}
