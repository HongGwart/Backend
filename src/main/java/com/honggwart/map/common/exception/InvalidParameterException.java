package com.honggwart.map.common.exception;

/** 요청 파라미터가 계약에 어긋날 때. API 계층에서 400으로 매핑된다(API.md §4). */
public class InvalidParameterException extends RuntimeException {

    public InvalidParameterException(String message) {
        super(message);
    }
}
