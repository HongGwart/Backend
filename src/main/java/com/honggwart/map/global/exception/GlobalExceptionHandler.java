package com.honggwart.map.global.exception;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;

import jakarta.persistence.EntityNotFoundException;

/**
 * 예외 → HTTP 상태 매핑 (API.md §4).
 *
 * <p>모든 4xx·5xx가 {@code { "error": { code, message } }} 한 가지 형태로만 나가도록 모아둔다.
 * 컨트롤러마다 제각각 오류를 만들면 클라이언트가 응답 형태를 신뢰할 수 없다.
 */
@RestControllerAdvice
public class GlobalExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(GlobalExceptionHandler.class);

    /**
     * 애플리케이션이 의도적으로 던진 예외. 상태 코드와 코드명은 {@link ErrorCode}가 단독으로 정한다.
     */
    @ExceptionHandler(CustomException.class)
    public ResponseEntity<ErrorResponse> handleCustom(CustomException exception) {
        ErrorCode errorCode = exception.getErrorCode();
        return ResponseEntity.status(errorCode.getStatus())
                .body(ErrorResponse.of(errorCode, exception.getMessage()));
    }

    /** JPA가 지연 로딩 프록시 해석에 실패했을 때 — 사용자에게는 노드 부재와 구분되지 않는다. */
    @ExceptionHandler(EntityNotFoundException.class)
    public ResponseEntity<ErrorResponse> handleEntityNotFound(EntityNotFoundException exception) {
        return ResponseEntity.status(HttpStatus.NOT_FOUND)
                .body(ErrorResponse.of(ErrorCode.NODE_NOT_FOUND, exception.getMessage()));
    }

    /** 필수 쿼리 파라미터 누락 — 예: {@code /api/route}에 fromNodeId가 없을 때. */
    @ExceptionHandler(MissingServletRequestParameterException.class)
    public ResponseEntity<ErrorResponse> handleMissingParameter(
            MissingServletRequestParameterException exception) {
        return ResponseEntity.badRequest().body(ErrorResponse.of(ErrorCode.INVALID_PARAMETER,
                "필수 파라미터가 없습니다: " + exception.getParameterName()));
    }

    /** 타입 불일치 — 예: 잘못된 {@code mode} 값이나 숫자가 아닌 nodeId. */
    @ExceptionHandler(MethodArgumentTypeMismatchException.class)
    public ResponseEntity<ErrorResponse> handleTypeMismatch(MethodArgumentTypeMismatchException exception) {
        return ResponseEntity.badRequest().body(ErrorResponse.of(ErrorCode.INVALID_PARAMETER,
                "파라미터 값이 올바르지 않습니다: %s=%s".formatted(exception.getName(), exception.getValue())));
    }

    /** 요청 본문 Bean Validation 실패 (관리자 API의 생성·수정 요청). */
    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<ErrorResponse> handleValidation(MethodArgumentNotValidException exception) {
        String message = exception.getBindingResult().getFieldErrors().stream()
                .map(error -> "%s: %s".formatted(error.getField(), error.getDefaultMessage()))
                .findFirst()
                .orElse(ErrorCode.INVALID_PARAMETER.getMessage());
        return ResponseEntity.badRequest().body(ErrorResponse.of(ErrorCode.INVALID_PARAMETER, message));
    }

    /** Malformed JSON, invalid UUIDs and non-numeric coordinates are client errors. */
    @ExceptionHandler(HttpMessageNotReadableException.class)
    public ResponseEntity<ErrorResponse> handleUnreadableBody(HttpMessageNotReadableException exception) {
        return ResponseEntity.badRequest().body(ErrorResponse.of(ErrorCode.INVALID_PARAMETER,
                "요청 본문의 형식이나 값이 올바르지 않습니다."));
    }

    /**
     * 마지막 방어선.
     *
     * <p>예상 못 한 예외의 메시지를 그대로 내보내지 않는다 — 내부 구조가 노출될 수 있어서다.
     * 원인은 로그로만 남긴다.
     */
    @ExceptionHandler(Exception.class)
    public ResponseEntity<ErrorResponse> handleUnexpected(Exception exception) {
        log.error("처리되지 않은 예외", exception);
        return ResponseEntity.status(ErrorCode.INTERNAL_ERROR.getStatus())
                .body(ErrorResponse.of(ErrorCode.INTERNAL_ERROR));
    }
}
