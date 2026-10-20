package com.honggwart.map.domain.place.api;

import com.honggwart.map.domain.place.application.PlaceQueryService;
import com.honggwart.map.global.exception.*;
import java.util.*;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.web.bind.annotation.*;

@RestController
@Tag(name="장소")
public class PlaceController {
    private final PlaceQueryService queries;
    public PlaceController(PlaceQueryService queries){this.queries=queries;}
    @GetMapping("/api/places/{placeId}")
    @Operation(summary="장소와 전체 출입구 조회",description="논리적 장소 ID로 조회합니다. 건물 앵커는 출입구 목록에 포함하지 않습니다.")
    public PlaceQueryService.Detail get(@PathVariable UUID placeId){return queries.get(placeId);}
    @GetMapping("/api/places")
    @Operation(summary="장소 일괄 조회",description="쉼표로 구분한 UUID 최대 100개. 최초 순서 유지, 중복 제거, 없는 ID는 missingPlaceIds.")
    public PlaceQueryService.Batch batch(@RequestParam String placeIds){
        String[] parts=placeIds.split(",",-1);
        if(parts.length>100)throw new CustomException(ErrorCode.INVALID_PARAMETER);
        try{return queries.batch(Arrays.stream(parts).map(String::strip).map(UUID::fromString).toList());}
        catch(IllegalArgumentException ex){throw new CustomException(ErrorCode.INVALID_PARAMETER,"placeIds는 UUID 목록이어야 합니다.");}
    }
}
