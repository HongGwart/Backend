package com.honggwart.map.common.web;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;

import com.honggwart.map.common.exception.InvalidParameterException;
import com.honggwart.map.common.exception.NodeNotFoundException;
import com.honggwart.map.common.exception.RouteNotFoundException;

import jakarta.persistence.EntityNotFoundException;

/**
 * 예외 → HTTP 상태 매핑 (API.md §4).
 *
 * <p>모든 4xx·5xx가 {@code { "error": { code, message } }} 한 가지 형태로만 나가도록 모아둔다.
 * 컨트롤러마다 제각각 오류를 만들면 클라이언트가 응답 형태를 신뢰할 수 없다.
 */
@RestControllerAdvice
public class ApiExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(ApiExceptionHandler.class);

    @ExceptionHandler({NodeNotFoundException.class, EntityNotFoundException.class})
    public ResponseEntity<ErrorResponse> handleNodeNotFound(RuntimeException exception) {
        return ResponseEntity.status(HttpStatus.NOT_FOUND)
                .body(ErrorResponse.of("NODE_NOT_FOUND", exception.getMessage()));
    }

    @ExceptionHandler(RouteNotFoundException.class)
    public ResponseEntity<ErrorResponse> handleRouteNotFound(RouteNotFoundException exception) {
        return ResponseEntity.status(HttpStatus.NOT_FOUND)
                .body(ErrorResponse.of("ROUTE_NOT_FOUND", exception.getMessage()));
    }

    @ExceptionHandler(InvalidParameterException.class)
    public ResponseEntity<ErrorResponse> handleInvalidParameter(InvalidParameterException exception) {
        return ResponseEntity.badRequest()
                .body(ErrorResponse.of("INVALID_PARAMETER", exception.getMessage()));
    }

    /** 필수 쿼리 파라미터 누락 — 예: {@code /api/route}에 fromNodeId가 없을 때. */
    @ExceptionHandler(MissingServletRequestParameterException.class)
    public ResponseEntity<ErrorResponse> handleMissingParameter(
            MissingServletRequestParameterException exception) {
        return ResponseEntity.badRequest().body(ErrorResponse.of("INVALID_PARAMETER",
                "필수 파라미터가 없습니다: " + exception.getParameterName()));
    }

    /** 타입 불일치 — 예: 잘못된 {@code mode} 값이나 숫자가 아닌 nodeId. */
    @ExceptionHandler(MethodArgumentTypeMismatchException.class)
    public ResponseEntity<ErrorResponse> handleTypeMismatch(MethodArgumentTypeMismatchException exception) {
        return ResponseEntity.badRequest().body(ErrorResponse.of("INVALID_PARAMETER",
                "파라미터 값이 올바르지 않습니다: %s=%s".formatted(exception.getName(), exception.getValue())));
    }

    /** 요청 본문 Bean Validation 실패 (관리자 API의 생성·수정 요청). */
    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<ErrorResponse> handleValidation(MethodArgumentNotValidException exception) {
        String message = exception.getBindingResult().getFieldErrors().stream()
                .map(error -> "%s: %s".formatted(error.getField(), error.getDefaultMessage()))
                .findFirst()
                .orElse("요청 값이 올바르지 않습니다");
        return ResponseEntity.badRequest().body(ErrorResponse.of("INVALID_PARAMETER", message));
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
        return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
                .body(ErrorResponse.of("INTERNAL_ERROR", "서버 오류가 발생했습니다"));
    }
}
