package com.honggwart.map.domain.routing.domain;

import java.util.UUID;

import com.honggwart.map.global.exception.CustomException;
import com.honggwart.map.global.exception.ErrorCode;

/** Exactly one public identifier selects an endpoint; neither identifier is a graph sentinel. */
public record EndpointReference(Long nodeId, UUID placeId) {
    public EndpointReference {
        if ((nodeId == null) == (placeId == null)) {
            throw new CustomException(ErrorCode.INVALID_PARAMETER,
                    "각 끝점에는 nodeId 또는 placeId 중 하나만 지정해야 합니다.");
        }
    }

    public static EndpointReference node(long id) {
        return new EndpointReference(id, null);
    }
}
