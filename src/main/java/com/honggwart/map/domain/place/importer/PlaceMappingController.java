package com.honggwart.map.domain.place.importer;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.honggwart.map.global.exception.ErrorResponse;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;

@RestController
@RequestMapping("/api/admin/places/migration")
@Tag(name = "장소 전환 검수")
@SecurityRequirement(name = "adminApiKey")
@ApiResponse(responseCode = "default", description = "입력·소속·baseline 충돌 또는 관리자 인증 오류",
        content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
public class PlaceMappingController {
    private final PlaceMappingService service;

    public PlaceMappingController(PlaceMappingService service) {
        this.service = service;
    }

    @GetMapping("/diagnostics")
    @Operation(summary = "장소 전환 전 fingerprint·호실 후보·미매핑·보류 진단",
            description = "읽기 전용입니다. 후보를 자동으로 묶지 않으며 숫자 ID는 진단한 환경에서만 검수합니다.")
    public PlaceMappingService.Diagnostics diagnose() {
        return service.diagnose();
    }

    @PostMapping("/preview")
    @Operation(summary = "검수 manifest 전체를 검증한 후 롤백",
            description = "DB baseline과 레이어 revision을 검증합니다. 전체 변경을 실행 후 롤백하며 커밋 후 검색·그래프 이벤트는 실행하지 않습니다.")
    public PlaceMappingService.Report preview(@RequestBody PlaceMappingManifest manifest) {
        return service.preview(manifest);
    }

    @PostMapping("/apply")
    @Operation(summary = "검수 manifest를 원자적으로 적용",
            description = "같은 manifestId와 동일 payload 재실행은 무변경입니다. payload 재사용 충돌이나 진단 이후 변경은 409입니다.")
    public PlaceMappingService.Report apply(@RequestBody PlaceMappingManifest manifest) {
        return service.apply(manifest);
    }
}
