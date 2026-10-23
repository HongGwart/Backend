package com.honggwart.map.domain.search.domain;

import java.util.LinkedHashSet;
import java.util.List;

import com.honggwart.map.domain.node.domain.Node;
import com.honggwart.map.domain.node.domain.NodeAlias;
import com.honggwart.map.domain.node.domain.NodeType;

/**
 * 색인용 토큰 펼침 (SEARCH.md §3).
 *
 * <p>한 노드의 여러 표기('공학관 501호' ≡ 'T동 501호' ≡ 'T501')를 <b>색인 시점에</b> 모두
 * 만들어 두어 같은 {@code node_id}로 귀결시킨다. ES synonym filter를 쓰지 않는 이유가 이것이다 —
 * 동의어 규칙이 색인 데이터와 ES 설정 두 곳에 흩어지면 일관성의 단일 원천이 사라진다(§2).
 *
 * <p>공백 유무 변형('T 501'과 'T501')을 <b>둘 다</b> 생성하는 것도 여기 책임이다. §2의
 * {@code squeeze_space}는 다중 공백을 하나로 줄일 뿐 공백을 없애지 않으므로, 두 표기의 등가는
 * 분석기가 아니라 이 토큰 펼침이 담당한다.
 *
 * <p>대소문자는 정규화하지 않는다. §2의 {@code lowercase} 토큰 필터가 색인·질의 양쪽에 동일하게
 * 걸리므로 여기서 또 낮추면 원본 표기를 잃을 뿐 얻는 게 없다.
 */
public final class TokenGenerator {

    private TokenGenerator() {
    }

    /**
     * @param node         대상 노드
     * @param aliases      그 노드에 직접 붙은 별칭
     * @param parentNode   부모 상징 노드(없으면 null)
     * @param parentAliases 부모 상징 노드의 별칭
     * @return 중복 없는 토큰 목록. <b>검색 대상이 아니면 빈 목록</b>이다.
     */
    public static List<String> generate(Node node,
                                        List<NodeAlias> aliases,
                                        Node parentNode,
                                        List<NodeAlias> parentAliases) {
        // 색인 경로 양쪽(리스너·전체 재색인)에 조건을 거는 것과 별개로 여기서도 막는다.
        // 곡선 표현용 WAYPOINT·JUNCTION이 자동완성에 새어 나오면 원인 추적이 어렵다(§2).
        if (node == null || !node.isSearchable()) {
            return List.of();
        }

        LinkedHashSet<String> tokens = new LinkedHashSet<>();
        addIfPresent(tokens, node.getDisplayName());
        addIfPresent(tokens, node.getName());
        for (NodeAlias alias : safe(aliases)) {
            addIfPresent(tokens, alias.getAlias());
        }

        if (node.getNodeType() == NodeType.SYMBOLIC) {
            // 상징 노드는 자기 별칭과 표시명만. 호실 토큰은 만들지 않는다(§3 분기 규칙).
            return List.copyOf(tokens);
        }

        String roomNumber = node.getRoomNumber();
        if (roomNumber == null || roomNumber.isBlank()) {
            // 편의시설·POI 등 — 고유명 + 자기 별칭까지가 전부다.
            return List.copyOf(tokens);
        }

        for (String buildingAlias : buildingAliases(parentNode, parentAliases)) {
            tokens.add(buildingAlias + " " + roomNumber + "호");
            tokens.add(buildingAlias + roomNumber + "호");
            tokens.add(buildingAlias + " " + roomNumber);
            tokens.add(buildingAlias + roomNumber);
        }
        // 호실 단독. §3은 이 토큰의 가중치를 낮추라고 하지만, 1차 도큐먼트는 노드 단위 weight
        // 하나만 갖고 토큰별 가중치를 표현하지 못한다. 같은 목록에 넣되 이 한계를 남겨둔다.
        tokens.add(roomNumber + "호");
        tokens.add(roomNumber);

        return List.copyOf(tokens);
    }

    /**
     * 호실과 조합할 건물 표기들.
     *
     * <p>부모의 {@code name}도 포함한다. 별칭 테이블에 정규명이 들어 있지 않은 건물이 있으면
     * '공학관 501호'처럼 가장 기본적인 표기가 통째로 빠지기 때문이다.
     */
    private static List<String> buildingAliases(Node parentNode, List<NodeAlias> parentAliases) {
        LinkedHashSet<String> buildings = new LinkedHashSet<>();
        if (parentNode != null) {
            addIfPresent(buildings, parentNode.getName());
        }
        for (NodeAlias alias : safe(parentAliases)) {
            addIfPresent(buildings, alias.getAlias());
        }
        return List.copyOf(buildings);
    }

    private static void addIfPresent(LinkedHashSet<String> target, String value) {
        if (value == null) {
            return;
        }
        String normalized = value.trim().replaceAll(" +", " ");
        if (!normalized.isEmpty()) {
            target.add(normalized);
        }
    }

    private static <T> List<T> safe(List<T> values) {
        return values == null ? List.of() : values;
    }
}
