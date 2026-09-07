package com.honggwart.map.domain.search.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.honggwart.map.domain.node.domain.Node;
import com.honggwart.map.domain.node.domain.NodeAlias;
import com.honggwart.map.domain.node.domain.NodeType;

/**
 * SEARCH.md §3 토큰 펼침 규칙 검증 ("검증 &gt; TokenGeneratorTest").
 */
class TokenGeneratorTest {

    private static Node building() {
        return Node.builder()
                .name("공학관").displayName("공학관")
                .lat(37.5511).lng(126.9253).floor(0)
                .nodeType(NodeType.SYMBOLIC).searchable(true)
                .build();
    }

    private static Node room() {
        return Node.builder()
                .name("공학관 501호").displayName("공학관 501호")
                .lat(37.5511).lng(126.9256).floor(5)
                .nodeType(NodeType.POI).searchable(true).roomNumber("501")
                .parentNode(building())
                .build();
    }

    private static List<NodeAlias> aliases(Node node, String... values) {
        return java.util.Arrays.stream(values)
                .map(value -> NodeAlias.builder().node(node).alias(value).build())
                .toList();
    }

    @Test
    @DisplayName("강의실: 건물 별칭 × 호실 조합이 모두 생성된다")
    void roomExpandsAcrossBuildingAliases() {
        Node parent = building();
        List<String> tokens = TokenGenerator.generate(
                room(), List.of(), parent, aliases(parent, "공학관", "T동", "T"));

        assertThat(tokens).contains(
                "공학관 501호", "T동 501호", "T 501호",     // 건물별칭 + 호실 + "호"
                "공학관501호", "T501호",                    // 공백 없는 변형
                "공학관 501", "T동 501", "T 501",           // 번호만
                "T501", "공학관501",                        // 공백 없는 번호만
                "501호", "501");                            // 호실 단독
    }

    @Test
    @DisplayName("공백 있는 표기와 없는 표기를 둘 다 만든다 ('T 501' ≡ 'T501')")
    void generatesBothSpacedAndUnspacedVariants() {
        Node parent = building();
        List<String> tokens = TokenGenerator.generate(
                room(), List.of(), parent, aliases(parent, "T"));

        // §2의 squeeze_space는 다중 공백을 줄일 뿐 공백을 없애지 않는다.
        // 두 표기의 등가는 분석기가 아니라 이 토큰 펼침이 담당한다.
        assertThat(tokens).contains("T 501", "T501", "T 501호", "T501호");
    }

    @Test
    @DisplayName("강의실의 고유 별칭이 함께 색인된다")
    void includesOwnAliases() {
        Node parent = building();
        Node room = room();
        List<String> tokens = TokenGenerator.generate(
                room, aliases(room, "전자공학과 사무실"), parent, aliases(parent, "T동"));

        assertThat(tokens).contains("전자공학과 사무실");
    }

    @Test
    @DisplayName("SYMBOLIC 노드는 자기 별칭만 — 호실 토큰을 만들지 않는다")
    void symbolicNodeHasNoRoomTokens() {
        Node parent = building();
        List<String> tokens = TokenGenerator.generate(
                parent, aliases(parent, "공학관", "T동", "T"), null, List.of());

        assertThat(tokens).containsExactlyInAnyOrder("공학관", "T동", "T");
        assertThat(tokens).noneMatch(token -> token.contains("501"));
        assertThat(tokens).noneMatch(token -> token.endsWith("호"));
    }

    @Test
    @DisplayName("searchable=false인 WAYPOINT는 색인 대상에서 제외된다")
    void nonSearchableNodeProducesNoTokens() {
        Node waypoint = Node.builder()
                .lat(37.5511).lng(126.9250).floor(0)
                .nodeType(NodeType.WAYPOINT).searchable(false)
                .build();

        // 곡선 표현용 노드가 자동완성에 새어 나오면 안 된다(SEARCH.md §2).
        assertThat(TokenGenerator.generate(waypoint, List.of(), null, List.of())).isEmpty();
    }

    @Test
    @DisplayName("searchable=false면 이름이 있어도 토큰을 만들지 않는다")
    void nonSearchableNamedNodeStillExcluded() {
        Node hidden = Node.builder()
                .name("숨김 노드").displayName("숨김 노드")
                .lat(37.5511).lng(126.9250).floor(1)
                .nodeType(NodeType.POI).searchable(false).roomNumber("101")
                .parentNode(building())
                .build();

        assertThat(TokenGenerator.generate(hidden, List.of(), building(), List.of())).isEmpty();
    }

    @Test
    @DisplayName("편의시설·POI는 고유명과 자기 별칭만 — 부모 조합을 만들지 않는다")
    void facilityUsesOwnNameOnly() {
        Node parent = Node.builder()
                .name("학생회관").displayName("학생회관").lat(37.5517).lng(126.9264).floor(0)
                .nodeType(NodeType.SYMBOLIC).searchable(true).build();
        Node cafe = Node.builder()
                .name("학생회관 카페").displayName("학생회관 카페")
                .lat(37.5517).lng(126.9265).floor(1)
                .nodeType(NodeType.POI).searchable(true).parentNode(parent)
                .build();

        List<String> tokens = TokenGenerator.generate(
                cafe, aliases(cafe, "카페"), parent, aliases(parent, "학관"));

        assertThat(tokens).containsExactlyInAnyOrder("학생회관 카페", "카페");
        // 호실이 없으므로 건물 별칭과의 조합은 만들지 않는다(§3 분기 규칙).
        assertThat(tokens).doesNotContain("학관 학생회관 카페");
    }

    @Test
    @DisplayName("부모의 정규명도 건물 표기에 포함된다 — 별칭 테이블에 없어도")
    void parentNameIsUsedEvenWhenNotAliased() {
        Node parent = building();
        // 별칭에 "공학관"이 없는 상황. 정규명을 안 넣으면 가장 기본 표기가 통째로 빠진다.
        List<String> tokens = TokenGenerator.generate(
                room(), List.of(), parent, aliases(parent, "T동"));

        assertThat(tokens).contains("공학관 501호");
    }

    @Test
    @DisplayName("부모가 없는 강의실은 호실 단독 토큰만 만든다")
    void roomWithoutParentOnlyGeneratesRoomTokens() {
        Node orphan = Node.builder()
                .name("101호").displayName("101호")
                .lat(37.5511).lng(126.9250).floor(1)
                .nodeType(NodeType.POI).searchable(true).roomNumber("101")
                .build();

        List<String> tokens = TokenGenerator.generate(orphan, List.of(), null, List.of());

        assertThat(tokens).contains("101호", "101");
    }

    @Test
    @DisplayName("토큰에 중복이 없다")
    void tokensAreDistinct() {
        Node parent = building();
        List<String> tokens = TokenGenerator.generate(
                room(), List.of(), parent, aliases(parent, "공학관", "공학관", "T동"));

        assertThat(tokens).doesNotHaveDuplicates();
    }

    @Test
    @DisplayName("앞뒤 공백과 중복 공백이 정리된다")
    void normalizesWhitespace() {
        Node parent = building();
        List<String> tokens = TokenGenerator.generate(
                room(), List.of(), parent, aliases(parent, "  T동  ", "T   동"));

        assertThat(tokens).contains("T동 501호", "T 동 501호");
        assertThat(tokens).noneMatch(token -> token.startsWith(" ") || token.endsWith(" "));
        assertThat(tokens).noneMatch(token -> token.contains("  "));
    }

    @Test
    @DisplayName("대소문자는 낮추지 않는다 — ES lowercase 필터가 색인·질의에 동일하게 건다")
    void preservesOriginalCase() {
        Node parent = building();
        List<String> tokens = TokenGenerator.generate(
                room(), List.of(), parent, aliases(parent, "T"));

        // 여기서 낮추면 원본 표기만 잃는다. 매칭은 §2의 lowercase 필터가 책임진다.
        assertThat(tokens).contains("T501");
        assertThat(tokens).doesNotContain("t501");
    }
}
