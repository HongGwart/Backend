package com.honggwart.map.domain.facility.api;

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
import com.honggwart.map.domain.facility.application.AdminFacilityService;
import com.honggwart.map.domain.facility.domain.Facility;
import com.honggwart.map.domain.facility.dto.request.FacilityCreateRequest;

import jakarta.validation.Valid;

/**
 * 시설 관리자 API (API.md §3).
 *
 * <p>관리자 API 키 인증이 필요하다.
 */
@Tag(name = "시설 관리")
@ApiResponse(responseCode = "default", description = "오류 응답",
        content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
@SecurityRequirement(name = "adminApiKey")
@ApiResponse(responseCode = "401", description = "관리자 API 키 누락 또는 불일치",
        content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
@ApiResponse(responseCode = "409", description = "노드의 시설 중복, 건물 분류 충돌 또는 소개가 등록된 시설의 노드 재지정",
        content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
@RestController
@RequestMapping("/api/admin/facilities")
public class AdminFacilityController {

    private final AdminFacilityService adminFacilityService;

    public AdminFacilityController(AdminFacilityService adminFacilityService) {
        this.adminFacilityService = adminFacilityService;
    }

    @Operation(summary = "시설 생성")
    @ApiResponse(responseCode = "201", description = "생성 완료")
    @PostMapping
    public ResponseEntity<IdResponse> createFacility(
            @Valid @RequestBody FacilityCreateRequest request) {
        Facility saved = save(null, request);
        return ResponseEntity.created(URI.create("/api/admin/facilities/" + saved.getId()))
                .body(new IdResponse(saved.getId()));
    }

    @Operation(summary = "시설 수정")
    @ApiResponse(responseCode = "200", description = "조회 또는 처리 성공")
    @PutMapping("/{id}")
    public IdResponse updateFacility(@PathVariable("id") long id,
                                     @Valid @RequestBody FacilityCreateRequest request) {
        return new IdResponse(save(id, request).getId());
    }

    @Operation(summary = "시설 삭제")
    @ApiResponse(responseCode = "204", description = "삭제 완료", content = @Content)
    @DeleteMapping("/{id}")
    public ResponseEntity<Void> deleteFacility(@PathVariable("id") long id) {
        adminFacilityService.deleteFacility(id);
        return ResponseEntity.noContent().build();
    }

    private Facility save(Long id, FacilityCreateRequest request) {
        return adminFacilityService.saveFacility(
                id, request.nodeId(), request.category(),
                request.onCampusOrDefault(), request.properties());
    }
}
