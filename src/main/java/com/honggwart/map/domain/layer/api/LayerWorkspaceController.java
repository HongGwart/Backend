package com.honggwart.map.domain.layer.api;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import com.honggwart.map.global.exception.ErrorResponse;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;

import static com.honggwart.map.domain.layer.dto.LayerDtos.*;
import java.net.URI;
import java.util.List;
import java.util.UUID;
import org.springframework.http.*;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import com.honggwart.map.domain.common.dto.IdResponse;
import com.honggwart.map.domain.layer.application.LayerWorkspaceService;
import com.honggwart.map.domain.layer.domain.OverlayImage;
import jakarta.validation.Valid;

@Tag(name = "레이어 관리")
@ApiResponse(responseCode = "default", description = "오류 응답",
        content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
@SecurityRequirement(name = "adminApiKey")
@ApiResponse(responseCode = "401", description = "관리자 API 키 누락 또는 불일치",
        content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
@RestController
@RequestMapping("/api/admin/layers")
public class LayerWorkspaceController {
    private final LayerWorkspaceService service;
    public LayerWorkspaceController(LayerWorkspaceService service) { this.service = service; }

    @Operation(summary = "레이어 목록 조회")
    @ApiResponse(responseCode = "200", description = "조회 또는 처리 성공")
    @GetMapping public List<Summary> list(@RequestParam(required=false) Integer protocolVersion) { return service.list(protocolVersion); }
    @Operation(summary = "레이어 생성")
    @ApiResponse(responseCode = "201", description = "생성 완료")
    @PostMapping public ResponseEntity<Summary> create(@Valid @RequestBody CreateRequest request) {
        Summary created = service.create(request);
        return ResponseEntity.created(URI.create("/api/admin/layers/" + created.id())).body(created);
    }
    @Operation(summary = "레이어 이름 변경")
    @ApiResponse(responseCode = "200", description = "조회 또는 처리 성공")
    @PutMapping("/{id}/name") public Summary rename(@PathVariable long id, @Valid @RequestBody RenameRequest request) { return service.rename(id, request); }
    @Operation(summary = "도면에 포함된 건물·층 등록")
    @PutMapping("/{id}/locations") public Summary locations(@PathVariable long id, @Valid @RequestBody LocationsRequest request) {
        return service.updateLocations(id,request);
    }
    @Operation(summary = "레이어 복사")
    @ApiResponse(responseCode = "201", description = "생성 완료")
    @PostMapping("/{id}/copy") public ResponseEntity<Summary> copy(@PathVariable long id, @Valid @RequestBody CopyRequest request) {
        Summary created = service.copy(id, request); return ResponseEntity.created(URI.create("/api/admin/layers/"+created.id())).body(created);
    }
    @Operation(summary = "레이어 삭제", description = "현재 레이어 이름을 confirmationName에 입력하고 expectedRevision을 함께 전달합니다.")
    @ApiResponse(responseCode = "204", description = "삭제 완료", content = @Content)
    @DeleteMapping("/{id}") public ResponseEntity<Void> delete(@PathVariable long id, @Valid @RequestBody DeleteRequest request) {
        service.delete(id, request); return ResponseEntity.noContent().build();
    }
    @Operation(summary = "레이어 GeoJSON 스냅샷 조회")
    @ApiResponse(responseCode = "200", description = "조회 또는 처리 성공")
    @GetMapping("/{id}/snapshot") public Snapshot snapshot(@PathVariable long id, @RequestParam(required=false) Integer protocolVersion) { return service.snapshot(id,protocolVersion); }
    @Operation(summary = "레이어 및 연결 레이어의 변경 버전 조회")
    @GetMapping("/{id}/revision") public Revision revision(@PathVariable long id, @RequestParam(required=false) Integer protocolVersion) { return service.revision(id, protocolVersion); }
    @Operation(summary = "레이어 GeoJSON 스냅샷 저장",
            description = "GeoJSON FeatureCollection과 이미지 변환 정보를 저장합니다. expectedRevision이 현재 revision과 다르면 409를 반환합니다.")
    @ApiResponse(responseCode = "200", description = "조회 또는 처리 성공")
    @PutMapping("/{id}/snapshot") public Snapshot save(@PathVariable long id, @RequestBody SnapshotRequest request) { return service.saveSnapshot(id, request); }

    @Operation(summary = "레이어 이미지 업로드")
    @ApiResponse(responseCode = "201", description = "생성 완료")
    @PostMapping(path="/{id}/images", consumes=MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<ImageMeta> upload(@PathVariable long id, @RequestParam long expectedRevision,
                                            @RequestPart("file") MultipartFile file,
                                            @RequestParam(required=false) Integer protocolVersion) {
        return ResponseEntity.status(HttpStatus.CREATED).body(service.uploadImage(id, expectedRevision, file,protocolVersion));
    }
    @Operation(summary = "레이어 이미지 원본 조회")
    @ApiResponse(responseCode = "200", description = "원본 이미지 바이너리. Content-Type은 업로드한 이미지 형식입니다.",
            content = @Content(mediaType = "image/*", schema = @Schema(type = "string", format = "binary")))
    @GetMapping("/{layerId}/images/{imageId}/content")
    public ResponseEntity<byte[]> image(@PathVariable long layerId, @PathVariable UUID imageId) {
        OverlayImage image = service.image(layerId, imageId);
        return ResponseEntity.ok().contentType(MediaType.parseMediaType(image.getContentType()))
                .eTag('"' + image.getContentHash() + '"').cacheControl(CacheControl.noCache()).body(image.getContent());
    }
    @Operation(summary = "레이어 이미지 삭제")
    @ApiResponse(responseCode = "204", description = "삭제 완료", content = @Content)
    @DeleteMapping("/{layerId}/images/{imageId}")
    public ResponseEntity<Void> deleteImage(@PathVariable long layerId, @PathVariable UUID imageId,
                                            @RequestParam long expectedRevision,
                                            @RequestParam(required=false) Integer protocolVersion) {
        service.deleteImage(layerId, imageId, expectedRevision,protocolVersion); return ResponseEntity.noContent().build();
    }
    @Operation(summary = "층간 연결 간선 생성", description = "transport는 STAIR 또는 ELEVATOR입니다. 두 레이어의 현재 revision을 전달합니다.")
    @ApiResponse(responseCode = "201", description = "생성 완료")
    @PostMapping("/vertical-connections")
    public ResponseEntity<IdResponse> vertical(@Valid @RequestBody VerticalConnectionRequest request) {
        long id = service.createVerticalConnection(request);
        return ResponseEntity.created(URI.create("/api/admin/edges/" + id)).body(new IdResponse(id));
    }
}
