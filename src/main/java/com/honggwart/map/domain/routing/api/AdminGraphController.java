package com.honggwart.map.domain.routing.api;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import com.honggwart.map.global.exception.ErrorResponse;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;

import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.honggwart.map.domain.routing.application.GraphRegistry;
import com.honggwart.map.domain.routing.dto.response.GraphReloadResponse;

/**
 * 그래프 운영 API (API.md §3).
 *
 * <p>관리자 API 키 인증이 필요하다.
 */
@Tag(name = "그래프 관리")
@ApiResponse(responseCode = "default", description = "오류 응답",
        content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
@SecurityRequirement(name = "adminApiKey")
@ApiResponse(responseCode = "401", description = "관리자 API 키 누락 또는 불일치",
        content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
@RestController
@RequestMapping("/api/admin/graph")
public class AdminGraphController {

    private final GraphRegistry graphRegistry;

    public AdminGraphController(GraphRegistry graphRegistry) {
        this.graphRegistry = graphRegistry;
    }

    /** 그래프 수동 재빌드. 평소에는 커밋 후 이벤트가 자동으로 부르므로 복구용이다. */
    @Operation(summary = "인메모리 경로 그래프 다시 불러오기")
    @ApiResponse(responseCode = "200", description = "조회 또는 처리 성공")
    @PostMapping("/reload")
    public GraphReloadResponse reloadGraph() {
        graphRegistry.reload();
        return new GraphReloadResponse(
                graphRegistry.snapshot().nodeCount(), graphRegistry.snapshot().edgeCount());
    }

    @Operation(summary = "그래프 적재 세대와 재시도 상태 조회")
    @ApiResponse(responseCode = "200", description = "조회 성공")
    @GetMapping("/status")
    public GraphRegistry.ReloadStatus reloadStatus() {
        return graphRegistry.reloadStatus();
    }
}
