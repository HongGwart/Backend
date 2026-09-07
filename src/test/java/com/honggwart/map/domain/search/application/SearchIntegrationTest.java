package com.honggwart.map.domain.search.application;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.elasticsearch.core.ElasticsearchOperations;

import com.honggwart.map.global.config.ElasticsearchConfig;
import com.honggwart.map.domain.search.dto.response.NodeDetailResponse;
import com.honggwart.map.domain.search.dto.response.NodeSuggestionResponse;
import com.honggwart.map.domain.search.domain.NodeDocument;
import com.honggwart.map.domain.search.application.NodeIndexer;
import com.honggwart.map.domain.search.application.SearchService;
import com.honggwart.map.helper.IntegrationTest;

/**
 * 검색 통합 검증 (SEARCH.md "검증 &gt; 통합 테스트" · API.md §1).
 *
 * <p>커스텀 ES 이미지(nori·icu)가 없으면 인덱스 생성부터 실패하므로, 이 테스트가 초록불이라는 것은
 * Phase 0에서 만든 검증 인프라가 실제로 제 역할을 한다는 뜻이기도 하다.
 */
class SearchIntegrationTest extends IntegrationTest {

    private static final long 공학관 = 1L;
    private static final long 공학관_501호 = 101L;
    private static final long 학생회관_카페 = 201L;
    private static final long 교외상점 = 203L;

    @Autowired
    private SearchService searchService;

    @Autowired
    private NodeIndexer nodeIndexer;

    @Autowired
    private ElasticsearchConfig elasticsearchConfig;

    @Autowired
    private ElasticsearchOperations elasticsearchOperations;

    @BeforeEach
    void indexSeed() {
        elasticsearchConfig.createIndexIfAbsent();
        nodeIndexer.reindexAll();
        // 색인 직후 검색이 가능해야 하므로 refresh를 명시한다(ES는 기본 1초 주기로 refresh한다).
        elasticsearchOperations.indexOps(NodeDocument.class).refresh();
    }

    @Test
    @DisplayName("q=공학 → 건물과 강의실이 모두 후보로 나온다 (Definition of Done 3)")
    void koreanPrefixReturnsBuildingAndRooms() {
        List<NodeSuggestionResponse> suggestions = searchService.autocomplete("공학", 10);

        assertThat(suggestions).isNotEmpty();
        assertThat(suggestions).extracting(NodeSuggestionResponse::nodeId).contains(공학관, 공학관_501호);
        assertThat(suggestions).extracting(NodeSuggestionResponse::displayName)
                .contains("공학관", "공학관 501호");
    }

    @Test
    @DisplayName("q=T → 별칭으로 색인된 노드들이 나오고 같은 nodeId가 중복되지 않는다")
    void aliasPrefixIsDistinctByNode() {
        List<NodeSuggestionResponse> suggestions = searchService.autocomplete("T", 20);

        assertThat(suggestions).isNotEmpty();
        // 한 노드가 여러 토큰('T동 501호', 'T501', 'T 501'…)에 걸려도 한 줄이어야 한다.
        assertThat(suggestions).extracting(NodeSuggestionResponse::nodeId).doesNotHaveDuplicates();
    }

    @Test
    @DisplayName("호실 표기 변형이 같은 노드로 귀결된다 (T501 ≡ T동 501호 ≡ 공학관 501호)")
    void roomNotationVariantsResolveToSameNode() {
        for (String query : List.of("T501", "T동 501", "공학관 501", "501호")) {
            assertThat(searchService.autocomplete(query, 10))
                    .as("q=%s", query)
                    .extracting(NodeSuggestionResponse::nodeId)
                    .contains(공학관_501호);
        }
    }

    @Test
    @DisplayName("대소문자를 가리지 않는다 (t501 → T501)")
    void queryIsCaseInsensitive() {
        assertThat(searchService.autocomplete("t501", 10))
                .extracting(NodeSuggestionResponse::nodeId)
                .contains(공학관_501호);
    }

    @Test
    @DisplayName("검색 불가 노드(WAYPOINT·JUNCTION)는 결과에 새어 나오지 않는다")
    void nonSearchableNodesNeverAppear() {
        // 색인된 문서 전체가 searchable 노드여야 한다.
        List<Long> indexed = elasticsearchOperations
                .search(org.springframework.data.elasticsearch.client.elc.NativeQuery.builder()
                                .withQuery(query -> query.matchAll(match -> match))
                                .withMaxResults(500)
                                .build(),
                        NodeDocument.class)
                .stream().map(hit -> hit.getContent().getNodeId()).toList();

        assertThat(indexed).isNotEmpty();
        assertThat(indexed).doesNotContain(301L, 302L, 401L, 411L);
    }

    @Test
    @DisplayName("편의시설은 category가 채워지고 일반 노드는 null이다")
    void categoryPresentOnlyForFacilities() {
        List<NodeSuggestionResponse> cafe = searchService.autocomplete("카페", 10);
        assertThat(cafe).filteredOn(suggestion -> suggestion.nodeId() == 학생회관_카페)
                .singleElement()
                .satisfies(suggestion -> assertThat(suggestion.category()).isEqualTo("CAFE"));

        assertThat(searchService.autocomplete("공학관 501호", 10))
                .filteredOn(suggestion -> suggestion.nodeId() == 공학관_501호)
                .singleElement()
                .satisfies(suggestion -> assertThat(suggestion.category()).isNull());
    }

    @Test
    @DisplayName("limit이 지켜지고 빈 질의는 빈 목록이다")
    void respectsLimitAndEmptyQuery() {
        assertThat(searchService.autocomplete("공학", 1)).hasSize(1);
        assertThat(searchService.autocomplete("   ", 10)).isEmpty();
        assertThat(searchService.autocomplete(null, 10)).isEmpty();
    }

    @Test
    @DisplayName("findById는 RDB에서 상세를 읽는다 — parent·entrances·facility 포함")
    void findByIdReadsFromRelationalDatabase() {
        NodeDetailResponse detail = searchService.findById(공학관_501호).orElseThrow();

        assertThat(detail.nodeType()).isEqualTo("POI");
        assertThat(detail.displayName()).isEqualTo("공학관 501호");
        assertThat(detail.floor()).isEqualTo("5");
        assertThat(detail.floorOrder()).isEqualTo(5);
        assertThat(detail.roomNumber()).isEqualTo("501");
        assertThat(detail.parent()).isNotNull();
        assertThat(detail.parent().nodeId()).isEqualTo(공학관);
        assertThat(detail.facility()).isNull();
    }

    @Test
    @DisplayName("건물 상세에는 ENTRANCE 자식이 대표 입구 플래그와 함께 담긴다")
    void buildingDetailListsEntrances() {
        NodeDetailResponse detail = searchService.findById(공학관).orElseThrow();

        assertThat(detail.entrances()).hasSize(3)
                .extracting(NodeDetailResponse.EntranceSummary::name)
                .containsExactlyInAnyOrder("정문", "후문", "3층 연결통로");
        assertThat(detail.entrances()).filteredOn(NodeDetailResponse.EntranceSummary::isPrimary).hasSize(1);
    }

    @Test
    @DisplayName("교외 상점 상세는 facility.onCampus = false")
    void offCampusShopDetail() {
        NodeDetailResponse detail = searchService.findById(교외상점).orElseThrow();

        assertThat(detail.facility()).isNotNull();
        assertThat(detail.facility().onCampus()).isFalse();
        assertThat(detail.facility().category()).isEqualTo("RESTAURANT");
    }

    @Test
    @DisplayName("미존재 nodeId는 빈 Optional")
    void missingNodeReturnsEmpty() {
        assertThat(searchService.findById(999_999L)).isEmpty();
    }

    @Test
    @DisplayName("인덱스가 동적 매핑이 아니라 SEARCH.md §2 settings로 만들어졌다")
    void indexUsesConfiguredAnalyzers() {
        // 설정은 "index" 아래에 중첩되어 오므로 문자열 전체에서 확인한다.
        String settings = elasticsearchOperations.indexOps(NodeDocument.class).getSettings(true).toString();

        // 이 설정이 빠지면 ES가 필드를 동적 매핑해 ngram_tokens가 평범한 text가 되고,
        // 오류 없이 prefix 검색만 조용히 망가진다. 그래서 명시적으로 확인한다.
        assertThat(settings)
                .contains("place_index_analyzer")
                .contains("place_search_analyzer")
                .contains("place_keyword_normalizer")
                .contains("nori_tokenizer")
                .contains("icu_normalizer")
                .contains("edge_ngram");
    }

    @Test
    @DisplayName("재색인은 멱등이다 — 두 번 돌려도 문서 수가 같다")
    void reindexIsIdempotent() {
        int first = nodeIndexer.reindexAll();
        int second = nodeIndexer.reindexAll();

        assertThat(first).isEqualTo(second);
        assertThat(first).isGreaterThanOrEqualTo(8);
    }
}
