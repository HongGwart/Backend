package com.honggwart.map.domain.graph.api;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import com.honggwart.map.global.exception.ErrorResponse;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;

import java.net.URI;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.honggwart.map.domain.common.dto.IdResponse;
import com.honggwart.map.domain.graph.application.AdminEdgeService;
import com.honggwart.map.domain.graph.domain.Edge;
import com.honggwart.map.domain.graph.dto.request.EdgeCreateRequest;

import jakarta.validation.Valid;

/**
 * 간선 관리자 API (API.md §3).
 *
 * <p>관리자 API 키 인증이 필요하다.
 */
@Tag(name = "간선 관리")
@ApiResponse(responseCode = "default", description = "오류 응답",
        content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
@SecurityRequirement(name = "adminApiKey")
@ApiResponse(responseCode = "401", description = "관리자 API 키 누락 또는 불일치",
        content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
@RestController
@RequestMapping("/api/admin/edges")
public class AdminEdgeController {

    private final AdminEdgeService adminEdgeService;

    public AdminEdgeController(AdminEdgeService adminEdgeService) {
        this.adminEdgeService = adminEdgeService;
    }

    @Operation(summary = "간선 생성")
    @ApiResponse(responseCode = "201", description = "생성 완료")
    @PostMapping
    public ResponseEntity<IdResponse> createEdge(@Valid @RequestBody EdgeCreateRequest request) {
        Edge saved = save(null, request);
        return ResponseEntity.created(URI.create("/api/admin/edges/" + saved.getId()))
                .body(new IdResponse(saved.getId()));
    }

    @Operation(summary = "간선 수정")
    @ApiResponse(responseCode = "200", description = "조회 또는 처리 성공")
    @PutMapping("/{id}")
    public IdResponse updateEdge(@PathVariable("id") long id,
                                 @Valid @RequestBody EdgeCreateRequest request) {
        return new IdResponse(save(id, request).getId());
    }

    @Operation(summary = "간선 삭제")
    @ApiResponse(responseCode = "204", description = "삭제 완료", content = @Content)
    @DeleteMapping("/{id}")
    public ResponseEntity<Void> deleteEdge(@PathVariable("id") long id) {
        adminEdgeService.deleteEdge(id);
        return ResponseEntity.noContent().build();
    }

    private Edge save(Long id, EdgeCreateRequest request) {
        return adminEdgeService.saveEdge(
                id,
                request.fromNodeId(), request.toNodeId(),
                request.weight(), request.edgeType(),
                request.isIndoor(), request.bidirectionalOrDefault(),
                request.properties());
    }
}
