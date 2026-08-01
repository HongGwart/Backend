package com.honggwart.map.domain.search.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import com.honggwart.map.domain.node.domain.Node;
import com.honggwart.map.domain.node.dao.NodeAliasRepository;
import com.honggwart.map.domain.node.dao.NodeRepository;
import com.honggwart.map.support.IntegrationTestSupport;

/**
 * 실제 시드 데이터로 토큰이 SEARCH.md 예시대로 나오는지 확인한다.
 *
 * <p>단위 테스트는 손으로 만든 노드를 쓰므로, 시드의 별칭이 실제로 문서가 드는 예시
 * ('공학관 501호' ≡ 'T동 501호' ≡ 'T501')를 만들어내는지는 별도로 확인해야 한다.
 */
class SeedTokenGenerationTest extends IntegrationTestSupport {

    private static final long 공학관 = 1L;
    private static final long 공학관_501호 = 101L;
    private static final long 학생회관_카페 = 201L;
    private static final long 실외_웨이포인트 = 301L;

    @Autowired
    private NodeRepository nodeRepository;

    @Autowired
    private NodeAliasRepository nodeAliasRepository;

    private List<String> tokensFor(long nodeId, Long parentId) {
        Node node = nodeRepository.findById(nodeId).orElseThrow();
        // 지연 로딩 프록시를 건드리지 않도록 부모를 명시적으로 조회한다.
        Node parent = parentId == null ? null : nodeRepository.findById(parentId).orElseThrow();
        return TokenGenerator.generate(
                node,
                nodeAliasRepository.findAllByNodeId(nodeId),
                parent,
                parent == null ? List.of() : nodeAliasRepository.findAllByNodeId(parentId));
    }

    @Test
    @DisplayName("공학관 501호: SEARCH.md 예시 토큰이 모두 생성된다")
    void engineeringRoom501ProducesDocumentedTokens() {
        List<String> tokens = tokensFor(공학관_501호, 공학관);

        // SEARCH.md §2 도큐먼트 예시: ["공학관 501호", "T동 501호", "T501", "전자공학과 사무실"]
        assertThat(tokens).contains("공학관 501호", "T동 501호", "T501", "전자공학과 사무실");
        // 시드에 '공학' 별칭이 있으므로 DoD의 q=공학 검색이 이 노드에도 닿는다.
        assertThat(tokens).contains("공학 501호", "공학501");
    }

    @Test
    @DisplayName("공학관(SYMBOLIC): 별칭만 나오고 호실 토큰은 없다")
    void engineeringBuildingProducesAliasesOnly() {
        List<String> tokens = tokensFor(공학관, null);

        assertThat(tokens).containsExactlyInAnyOrder("공학관", "T동", "T", "공학");
        assertThat(tokens).noneMatch(token -> token.contains("501"));
    }

    @Test
    @DisplayName("편의시설: 고유명과 별칭만 나온다")
    void facilityProducesOwnNamesOnly() {
        List<String> tokens = tokensFor(학생회관_카페, 3L);

        assertThat(tokens).containsExactlyInAnyOrder("학생회관 카페", "카페");
    }

    @Test
    @DisplayName("실외 보행 노드는 토큰이 없다 — 자동완성에 새어 나오지 않는다")
    void outdoorWaypointProducesNoTokens() {
        assertThat(tokensFor(실외_웨이포인트, null)).isEmpty();
    }

    @Test
    @DisplayName("searchable=false인 시드 노드는 전부 토큰이 없다")
    void everyNonSearchableSeedNodeProducesNoTokens() {
        List<Node> all = nodeRepository.findAll();
        List<Node> nonSearchable = all.stream().filter(node -> !node.isSearchable()).toList();

        assertThat(nonSearchable).isNotEmpty();
        assertThat(nonSearchable).allSatisfy(node ->
                assertThat(TokenGenerator.generate(
                        node, nodeAliasRepository.findAllByNodeId(node.getId()), null, List.of()))
                        .as("node %d", node.getId())
                        .isEmpty());
    }

    @Test
    @DisplayName("searchable=true인 시드 노드는 전부 토큰이 하나 이상 있다")
    void everySearchableSeedNodeProducesTokens() {
        List<Node> searchable = nodeRepository.findAllBySearchableTrue();

        assertThat(searchable).hasSizeGreaterThanOrEqualTo(8);
        assertThat(searchable).allSatisfy(node -> {
            Long parentId = node.getParentNode() == null ? null : node.getParentNode().getId();
            assertThat(tokensFor(node.getId(), parentId))
                    .as("node %d (%s)", node.getId(), node.getName())
                    .isNotEmpty();
        });
    }
}
