package com.honggwart.map.domain.layer.api;

import com.honggwart.map.domain.layer.application.FloorPlanCornerService;
import com.honggwart.map.domain.layer.dto.FloorPlanCornerDtos.Response;
import com.honggwart.map.domain.layer.dto.FloorPlanCornerDtos.SaveRequest;
import com.honggwart.map.global.exception.ErrorResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.*;

@Tag(name = "평면도 기준 꼭짓점")
@ApiResponse(responseCode = "400", description = "지원하지 않는 레이어 또는 올바르지 않은 요청",
        content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
@ApiResponse(responseCode = "404", description = "레이어 없음",
        content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
@RestController
public class FloorPlanCornerController {
    private final FloorPlanCornerService service;

    public FloorPlanCornerController(FloorPlanCornerService service) { this.service = service; }

    @Operation(summary = "평면도 기준 꼭짓점 조회", description = "인증 없이 조회합니다. 미등록 레이어는 imageId=null, points=[]입니다.")
    @ApiResponse(responseCode = "200", description = "조회 성공")
    @GetMapping("/api/layers/{layerId}/floor-plan-corners")
    public Response get(@PathVariable long layerId) { return service.get(layerId); }

    @Operation(summary = "평면도 기준 꼭짓점 저장",
            description = "기존 두 점을 함께 교체합니다. EPSG:4326 points[0]=corner1, points[1]=corner2 순서입니다.")
    @SecurityRequirement(name = "adminApiKey")
    @ApiResponse(responseCode = "200", description = "저장 성공; 증가한 레이어 revision 반환")
    @ApiResponse(responseCode = "401", description = "관리자 API 키 누락 또는 불일치",
            content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
    @ApiResponse(responseCode = "409", description = "레이어 revision 충돌",
            content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
    @PostMapping("/api/admin/layers/{layerId}/floor-plan-corners")
    public Response save(@PathVariable long layerId, @Valid @RequestBody SaveRequest request) {
        return service.save(layerId, request);
    }
}
