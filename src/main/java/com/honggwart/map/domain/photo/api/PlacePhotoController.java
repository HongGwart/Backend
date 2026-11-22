package com.honggwart.map.domain.photo.api;

import com.honggwart.map.domain.photo.application.PlacePhotoService;
import com.honggwart.map.domain.photo.dto.PlacePhotoDtos.PlacePhotoBatchResponse;
import com.honggwart.map.domain.photo.dto.PlacePhotoDtos.PlacePhotosResponse;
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
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@Tag(name = "장소 사진")
@ApiResponse(responseCode = "400", description = "잘못된 장소 UUID 또는 일괄 조회 목록",
        content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
@ApiResponse(responseCode = "500", description = "사진 조회 URL 서명 실패",
        content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
public class PlacePhotoController {
    private final PlacePhotoService photos;

    public PlacePhotoController(PlacePhotoService photos) {
        this.photos = photos;
    }

    @GetMapping("/api/places/{placeId}/photos")
    @Operation(summary = "장소 사진 조회",
            description = "장소 UUID에 등록된 사진의 GET 서명 URL을 표시 순서대로 반환합니다. 첫 사진이 대표 사진이며 "
                    + "사진 미등록은 빈 배열입니다. URL의 기본 유효기간은 15분이고 실제 파일 존재 여부는 확인하지 않습니다. "
                    + "보관된 장소도 기존 장소 상세 API와 같이 조회할 수 있습니다.")
    @ApiResponse(responseCode = "200", description = "조회 성공; 사진 미등록은 photos=[]")
    @ApiResponse(responseCode = "404", description = "장소 없음",
            content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
    public ResponseEntity<PlacePhotosResponse> get(@PathVariable UUID placeId) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(photos.get(placeId));
    }

    @GetMapping("/api/place-photos")
    @Operation(summary = "여러 장소의 사진 일괄 조회",
            description = "목록·즐겨찾기용. 입력은 최대 100개이며 중복 제거 후 최초 순서를 유지합니다. "
                    + "없는 장소는 missingPlaceIds, 사진이 없는 장소는 photos=[]로 items에 반환합니다. "
                    + "첫 사진을 대표 이미지로 사용할 수 있습니다.")
    @ApiResponse(responseCode = "200", description = "조회 성공; 없는 장소만 요청해도 items=[]로 반환")
    public ResponseEntity<PlacePhotoBatchResponse> batch(
            @Parameter(description = "쉼표로 구분한 장소 UUID 1~100개. 빈 항목은 허용하지 않습니다.",
                    style = ParameterStyle.FORM, explode = Explode.FALSE,
                    array = @ArraySchema(minItems = 1, maxItems = PlacePhotoService.MAX_BATCH_SIZE,
                            schema = @Schema(type = "string", format = "uuid")))
            @RequestParam String placeIds) {
        String[] values = placeIds.split(",", -1);
        if (values.length > PlacePhotoService.MAX_BATCH_SIZE) throw invalidIds();
        List<UUID> ids;
        try {
            ids = Arrays.stream(values).map(String::strip).map(UUID::fromString).toList();
        } catch (IllegalArgumentException exception) {
            throw invalidIds();
        }
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(photos.batch(ids));
    }

    private static CustomException invalidIds() {
        return new CustomException(ErrorCode.INVALID_PARAMETER, "placeIds에는 쉼표로 구분한 1~100개의 장소 UUID가 필요합니다.");
    }
}
