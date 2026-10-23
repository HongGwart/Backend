package com.honggwart.map.domain.facility.api;

import com.honggwart.map.domain.facility.application.FacilityQueryService;
import com.honggwart.map.domain.facility.dto.response.FacilityListResponse;
import com.honggwart.map.global.exception.ErrorResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@Tag(name = "편의시설")
public class FacilityController {
    private final FacilityQueryService facilities;

    public FacilityController(FacilityQueryService facilities) {
        this.facilities = facilities;
    }

    @Operation(summary = "편의시설 전체·카테고리별 목록 조회",
            description = "활성·검색 가능한 장소에 등록된 시설을 장소당 한 건씩 반환합니다. "
                    + "category를 생략하면 전체, 지정하면 앞뒤 공백 제거 후 대소문자를 구분해 정확히 일치하는 분류만 조회합니다. "
                    + "표시명·장소 UUID 오름차순이며 페이지 제한은 없습니다. 교내·교외 시설을 모두 포함합니다. "
                    + "미등록 카테고리는 빈 목록이고, 목록은 검증된 캠퍼스 전체 시설 재고를 뜻하지 않습니다.")
    @ApiResponse(responseCode = "200", description = "조회 성공")
    @ApiResponse(responseCode = "400", description = "빈 category 또는 32자를 초과한 category",
            content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
    @GetMapping("/api/facilities")
    public FacilityListResponse list(
            @Parameter(description = "생략하면 전체. 저장된 카테고리 코드로 필터링하며 enum으로 제한하지 않습니다.",
                    example = "CAFE", schema = @Schema(minLength = 1, maxLength = 32))
            @RequestParam(required = false) String category) {
        return facilities.list(category);
    }
}
