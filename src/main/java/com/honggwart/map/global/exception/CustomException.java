package com.honggwart.map.global.exception;

/**
 * 애플리케이션이 의도적으로 던지는 모든 예외의 단일 타입.
 *
 * <p>예외 클래스를 상황별로 늘리는 대신 {@link ErrorCode}로 구분한다 — 핸들러가 하나면
 * 응답 형태가 갈릴 여지가 없다.
 *
 * <p>메시지를 생략하면 {@code ErrorCode}의 기본 문구가 쓰이고, 넘기면 그 문구가 응답에 나간다
 * (예: 어떤 nodeId가 없었는지).
 */
public class CustomException extends RuntimeException {

    private final ErrorCode errorCode;

    public CustomException(ErrorCode errorCode) {
        super(errorCode.getMessage());
        this.errorCode = errorCode;
    }

    public CustomException(ErrorCode errorCode, String errorMessage) {
        super(errorMessage);
        this.errorCode = errorCode;
    }

    public ErrorCode getErrorCode() {
        return errorCode;
    }
}
