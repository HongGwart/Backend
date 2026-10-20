package com.honggwart.map.domain.place.api;

import com.honggwart.map.domain.place.application.*;
import com.honggwart.map.domain.place.domain.PlaceView;
import java.util.*;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/admin/places")
@Tag(name="장소 관리")
@SecurityRequirement(name="adminApiKey")
public class AdminPlaceController {
    public record ChangeRequest(PlaceCommands.ChangeSet changes,Map<Long,Long> expectedLayerRevisions) {}
    private final PlaceAdminService admin;
    public AdminPlaceController(PlaceAdminService admin){this.admin=admin;}
    @PostMapping("/changes")
    @Operation(summary="장소 생성·수정·재연결·보관을 원자적으로 반영",description="생성은 client UUID와 expectedVersion=null, 수정은 현재 version 필요. 지정한 장소만 전체 출입구 목록을 교체합니다. 관련 레이어 revision 필수.")
    public List<PlaceView> change(@RequestBody ChangeRequest request){return admin.change(request.changes(),request.expectedLayerRevisions());}
}
