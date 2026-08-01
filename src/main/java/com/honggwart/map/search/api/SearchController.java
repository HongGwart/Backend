package com.honggwart.map.search.api;

import java.util.List;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.honggwart.map.global.exception.CustomException;
import com.honggwart.map.global.exception.ErrorCode;
import com.honggwart.map.search.api.dto.NodeDetail;
import com.honggwart.map.search.api.dto.NodeSuggestion;
import com.honggwart.map.search.service.SearchService;

/**
 * 검색 API (API.md §1).
 *
 * <p>인증 비대상이다. 즐겨찾기·최근 검색 등 개인화가 전부 프론트엔드 담당이라 서버가 사용자를
 * 식별할 이유가 없고, 응답은 요청 파라미터만으로 결정된다.
 */
@RestController
public class SearchController {

    private static final int DEFAULT_LIMIT = 10;
    private static final int MAX_LIMIT = 50;

    private final SearchService searchService;

    public SearchController(SearchService searchService) {
        this.searchService = searchService;
    }

    /**
     * prefix 자동완성.
     *
     * <p>입력 정규화(NFC·소문자·공백 단일화)는 ES analyzer가 담당하므로 컨트롤러는 trim만 한다.
     */
    @GetMapping("/api/search/autocomplete")
    public AutocompleteResponse autocomplete(
            @RequestParam("q") String query,
            @RequestParam(value = "limit", defaultValue = "" + DEFAULT_LIMIT) int limit) {

        String trimmed = query == null ? "" : query.trim();
        if (trimmed.isEmpty()) {
            throw new CustomException(ErrorCode.INVALID_PARAMETER, "q는 1자 이상이어야 합니다");
        }
        if (limit < 1 || limit > MAX_LIMIT) {
            throw new CustomException(ErrorCode.INVALID_PARAMETER,
                    "limit은 1 이상 %d 이하여야 합니다".formatted(MAX_LIMIT));
        }
        return new AutocompleteResponse(searchService.autocomplete(trimmed, limit));
    }

    /** 노드 상세. 데이터 원천은 PostgreSQL이다(SEARCH.md §5). */
    @GetMapping("/api/nodes/{nodeId}")
    public NodeDetail node(@PathVariable("nodeId") long nodeId) {
        return searchService.findById(nodeId)
                .orElseThrow(() -> new CustomException(
                        ErrorCode.NODE_NOT_FOUND, "노드를 찾을 수 없습니다: " + nodeId));
    }

    /** 응답 단위는 node_id다. searchable=true인 노드만 나온다(SEARCH.md §2). */
    public record AutocompleteResponse(List<NodeSuggestion> suggestions) {
    }
}
