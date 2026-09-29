package com.honggwart.map.domain.routing.domain.graph;

import java.util.Map;

import com.honggwart.map.domain.node.domain.NodeType;

/**
 * 인메모리 그래프의 노드. JPA 엔티티가 아니라 값 객체다.
 *
 * <p>엔티티를 그대로 들고 있지 않는 이유: 그래프는 기동 시 한 번 적재해 요청마다 공유하는
 * 장수명 구조인데, 영속성 컨텍스트에 매인 엔티티를 그 자리에 두면 detached 프록시를
 * 요청 스레드에서 만지게 된다. 필요한 값만 복사해 불변으로 들고 있는다.
 *
 * <p><b>indoor 필드가 없다.</b> 실내/실외는 노드가 아니라 간선의 성질이다(DATA_MODEL.md §2).
 */
public record GraphNode(
        long id,
        double lat,
        double lng,
        String floor,
        int floorOrder,
        NodeType nodeType,
        String name,
        String displayName,
        Long parentNodeId,
        Map<String, Object> properties,
        Long sharedLayerId
) {
    // sharedLayerId는 편집 소유권이다. 공유 경로 노드의 floor=null/order=0은 높이를 추론하지 않는다.
    public GraphNode(long id, double lat, double lng, String floor, int floorOrder, NodeType nodeType,
                     String name, String displayName, Long parentNodeId, Map<String, Object> properties) {
        this(id, lat, lng, floor, floorOrder, nodeType, name, displayName, parentNodeId, properties, null);
    }

    public GraphNode(long id, double lat, double lng, int floor, NodeType nodeType,
                     String name, String displayName, Long parentNodeId, Map<String,Object> properties) {
        this(id, lat, lng, Integer.toString(floor), floor, nodeType, name, displayName, parentNodeId, properties);
    }
}
