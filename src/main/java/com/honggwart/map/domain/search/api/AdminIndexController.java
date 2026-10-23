package com.honggwart.map.domain.search.api;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import com.honggwart.map.global.exception.ErrorResponse;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;

import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.honggwart.map.domain.search.application.NodeIndexer;
import com.honggwart.map.domain.search.application.PlaceIndexSync;
import com.honggwart.map.domain.search.dto.response.ReindexResponse;

/**
 * 색인 운영 API (API.md §3).
 *
 * <p>관리자 API 키 인증이 필요하다.
 */
@Tag(name = "검색 색인 관리")
@ApiResponse(responseCode = "default", description = "오류 응답",
        content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
@SecurityRequirement(name = "adminApiKey")
@ApiResponse(responseCode = "401", description = "관리자 API 키 누락 또는 불일치",
        content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
@RestController
@RequestMapping("/api/admin/index")
public class AdminIndexController {

    private final NodeIndexer nodeIndexer;
    private final PlaceIndexSync placeIndex;

    public AdminIndexController(NodeIndexer nodeIndexer, PlaceIndexSync placeIndex) {
        this.nodeIndexer = nodeIndexer;
        this.placeIndex = placeIndex;
    }

    /** ES 전체 재색인. 토큰 규칙이 바뀌었거나 색인이 깨졌을 때 쓴다(SEARCH.md §6). */
    @Operation(summary = "현재 검색 색인 재생성",
            description = "장소 기능 활성화 시 장소 색인을, 비활성화 시 기존 노드 색인을 재생성합니다.")
    @ApiResponse(responseCode = "200", description = "조회 또는 처리 성공")
    @PostMapping("/reindex")
    public ReindexResponse reindex() {
        return new ReindexResponse(nodeIndexer.reindexAll());
    }

    @Operation(summary = "장소 검색 색인 사전 생성 및 검증",
            description = "장소 기능 플래그와 관계없이 별도 인덱스를 생성·검증한 뒤 places-current 별칭을 전환합니다. "
                    + "이전 인덱스는 보존하며 공개 검색이 사용하는 기능 플래그는 변경하지 않습니다.")
    @ApiResponse(responseCode = "200", description = "장소 색인 생성·검증·별칭 전환 성공")
    @PostMapping("/places/reindex")
    public ReindexResponse reindexPlaces() {
        return new ReindexResponse(placeIndex.rebuild());
    }
}
