package com.honggwart.map.domain.search.application;

import java.util.List;
import java.util.Optional;

import com.honggwart.map.domain.search.dto.response.NodeDetailResponse;
import com.honggwart.map.domain.search.dto.response.NodeSuggestionResponse;

/**
 * 검색 추상화 (SEARCH.md §1).
 *
 * <p>인터페이스로 두는 이유는 구현체 교체 가능성 때문이다 — 1차는 ES 하나뿐이지만
 * 향후 Trie·DB LIKE 구현으로 갈아끼울 수 있어야 한다.
 */
public interface SearchService {

    /**
     * prefix 자동완성.
     *
     * @return 장소 기능 활성화 시 물리적 문 수와 관계없이 장소당 한 줄. 비활성화 시 기존 노드당 한 줄.
     */
    List<NodeSuggestionResponse> autocomplete(String query, int limit);

    /** 노드 상세. ES가 아니라 RDB에서 읽는다. */
    Optional<NodeDetailResponse> findById(long nodeId);
}
