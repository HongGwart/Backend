package com.honggwart.map.domain.placeinfo.api;

import com.honggwart.map.domain.placeinfo.application.PlaceInfoService;
import com.honggwart.map.domain.placeinfo.dto.PlaceInfoDtos.*;
import com.honggwart.map.global.exception.CustomException;
import com.honggwart.map.global.exception.ErrorCode;
import com.honggwart.map.global.exception.ErrorResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.enums.Explode;
import io.swagger.v3.oas.annotations.enums.ParameterStyle;
import io.swagger.v3.oas.annotations.media.ArraySchema;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.util.*;
import org.springframework.web.bind.annotation.*;

@RestController
@Tag(name = "장소 소개")
@ApiResponse(responseCode = "400", description = "잘못된 건물 코드 또는 노드 ID",
        content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
public class PlaceInfoController {
    private final PlaceInfoService service;
    public PlaceInfoController(PlaceInfoService service) { this.service = service; }

    @Operation(summary = "건물 정보 조회", description = "건물 공식명, 소개, 주출입구와 운영시간 원문을 반환합니다. T와 T동을 같은 코드로 처리합니다.")
    @ApiResponse(responseCode = "200", description = "조회 성공; 소개 미등록은 null")
    @ApiResponse(responseCode = "404", description = "등록된 건물 없음",
            content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
    @ApiResponse(responseCode = "409", description = "건물 종류 또는 소속 관계 충돌",
            content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
    @GetMapping("/api/buildings/{buildingCode}")
    public BuildingInfoResponse building(@Parameter(example = "T") @PathVariable String buildingCode) {
        return service.building(buildingCode);
    }

    @Operation(summary = "선택한 장소의 소개 조회", description = "건물/일반 호실/시설의 소개를 서버에서 선택합니다. 기존 노드 상세 및 길찾기 API와 같은 nodeId를 사용합니다.")
    @ApiResponse(responseCode = "200", description = "조회 성공; 소개 없음은 MISSING, 분류/소속 미확인은 UNRESOLVED")
    @ApiResponse(responseCode = "404", description = "노드 없음",
            content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
    @GetMapping("/api/nodes/{nodeId}/place-info")
    public PlaceInfoResponse place(@Parameter(schema = @Schema(minimum = "1")) @PathVariable long nodeId) {
        return service.place(nodeId);
    }

    @Operation(summary = "여러 장소의 소개 일괄 조회", description = "겹친 마커/즐겨찾기 목록용. 입력은 최대 100개이며 중복 제거 후 최초 순서를 유지합니다. 없는 ID는 missingNodeIds로 반환합니다.")
    @ApiResponse(responseCode = "200", description = "조회 성공; 없는 ID만 요청해도 items=[], missingNodeIds=[...]로 반환")
    @GetMapping("/api/place-infos")
    public PlaceInfoBatchResponse places(
            @Parameter(description = "쉼표로 구분한 양수 노드 ID. 빈 항목은 허용하지 않습니다.",
                    style = ParameterStyle.FORM, explode = Explode.FALSE,
                    array = @ArraySchema(minItems = 1, maxItems = 100,
                            schema = @Schema(type = "integer", format = "int64", minimum = "1")))
            @RequestParam("nodeIds") String nodeIds) {
        String[] values = nodeIds.split(",", -1);
        if (values.length > PlaceInfoService.MAX_BATCH_SIZE) invalid();
        List<Long> ids = new ArrayList<>();
        for (String value : values) {
            String trimmed = value.strip();
            if (!trimmed.matches("[0-9]+")) invalid();
            try { ids.add(Long.parseLong(trimmed)); }
            catch (NumberFormatException exception) { invalid(); }
        }
        return service.places(ids);
    }

    private static void invalid() {
        throw new CustomException(ErrorCode.INVALID_PARAMETER, "nodeIds에는 쉼표로 구분한 1~100개의 양수 ID가 필요합니다.");
    }
}
