package com.honggwart.map.common.exception;

/** 존재하지 않는 노드를 참조했을 때. API 계층에서 404로 매핑된다(API.md §4). */
public class NodeNotFoundException extends RuntimeException {

    private final long nodeId;

    public NodeNotFoundException(long nodeId) {
        super("노드를 찾을 수 없습니다: " + nodeId);
        this.nodeId = nodeId;
    }

    public long getNodeId() {
        return nodeId;
    }
}
