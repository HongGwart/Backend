package com.honggwart.map.domain.search.api;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import com.honggwart.map.global.exception.ErrorResponse;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.honggwart.map.domain.search.application.SearchService;
import com.honggwart.map.domain.search.dto.response.AutocompleteResponse;
import com.honggwart.map.domain.search.dto.response.NodeDetailResponse;
import com.honggwart.map.global.exception.CustomException;
import com.honggwart.map.global.exception.ErrorCode;

/**
 * 검색 API (API.md §1).
 *
 * <p>인증 비대상이다. 즐겨찾기·최근 검색 등 개인화가 전부 프론트엔드 담당이라 서버가 사용자를
 * 식별할 이유가 없고, 응답은 요청 파라미터만으로 결정된다.
 */
@Tag(name = "검색")
@ApiResponse(responseCode = "default", description = "오류 응답",
        content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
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
    @Operation(summary = "노드 이름 자동완성")
    @ApiResponse(responseCode = "200", description = "조회 또는 처리 성공")
    @GetMapping("/api/search/autocomplete")
    public AutocompleteResponse autocomplete(
            @Parameter(description = "앞뒤 공백을 제외한 검색어. 최소 1자", example = "공학관") @RequestParam("q") String query,
            @Parameter(description = "최대 반환 개수 (1~50, 기본값 10)", schema = @Schema(minimum = "1", maximum = "50"))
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
    @Operation(summary = "노드 상세 조회")
    @ApiResponse(responseCode = "200", description = "조회 또는 처리 성공")
    @GetMapping("/api/nodes/{nodeId}")
    public NodeDetailResponse node(@PathVariable("nodeId") long nodeId) {
        return searchService.findById(nodeId)
                .orElseThrow(() -> new CustomException(
                        ErrorCode.NODE_NOT_FOUND, "노드를 찾을 수 없습니다: " + nodeId));
    }
}
