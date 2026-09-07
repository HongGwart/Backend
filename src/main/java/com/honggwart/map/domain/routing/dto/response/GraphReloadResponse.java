package com.honggwart.map.domain.routing.dto.response;

/** 그래프 재빌드 결과. 적재된 노드·간선 개수로 반영 여부를 확인한다. */
public record GraphReloadResponse(int nodes, int edges) {
}
