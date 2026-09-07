package com.honggwart.map.domain.layer.api;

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

@RestController
@RequestMapping("/api/admin/layers")
public class LayerWorkspaceController {
    private final LayerWorkspaceService service;
    public LayerWorkspaceController(LayerWorkspaceService service) { this.service = service; }

    @GetMapping public List<Summary> list() { return service.list(); }
    @PostMapping public ResponseEntity<Summary> create(@Valid @RequestBody CreateRequest request) {
        Summary created = service.create(request);
        return ResponseEntity.created(URI.create("/api/admin/layers/" + created.id())).body(created);
    }
    @PutMapping("/{id}/name") public Summary rename(@PathVariable long id, @Valid @RequestBody RenameRequest request) { return service.rename(id, request); }
    @PostMapping("/{id}/copy") public ResponseEntity<Summary> copy(@PathVariable long id, @Valid @RequestBody CopyRequest request) {
        Summary created = service.copy(id, request); return ResponseEntity.created(URI.create("/api/admin/layers/"+created.id())).body(created);
    }
    @DeleteMapping("/{id}") public ResponseEntity<Void> delete(@PathVariable long id, @Valid @RequestBody DeleteRequest request) {
        service.delete(id, request); return ResponseEntity.noContent().build();
    }
    @GetMapping("/{id}/snapshot") public Snapshot snapshot(@PathVariable long id) { return service.snapshot(id); }
    @PutMapping("/{id}/snapshot") public Snapshot save(@PathVariable long id, @RequestBody SnapshotRequest request) { return service.saveSnapshot(id, request); }

    @PostMapping(path="/{id}/images", consumes=MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<ImageMeta> upload(@PathVariable long id, @RequestParam long expectedRevision,
                                            @RequestPart("file") MultipartFile file) {
        return ResponseEntity.status(HttpStatus.CREATED).body(service.uploadImage(id, expectedRevision, file));
    }
    @GetMapping("/{layerId}/images/{imageId}/content")
    public ResponseEntity<byte[]> image(@PathVariable long layerId, @PathVariable UUID imageId) {
        OverlayImage image = service.image(layerId, imageId);
        return ResponseEntity.ok().contentType(MediaType.parseMediaType(image.getContentType()))
                .eTag('"' + image.getContentHash() + '"').cacheControl(CacheControl.noCache()).body(image.getContent());
    }
    @DeleteMapping("/{layerId}/images/{imageId}")
    public ResponseEntity<Void> deleteImage(@PathVariable long layerId, @PathVariable UUID imageId,
                                            @RequestParam long expectedRevision) {
        service.deleteImage(layerId, imageId, expectedRevision); return ResponseEntity.noContent().build();
    }
    @PostMapping("/vertical-connections")
    public ResponseEntity<IdResponse> vertical(@Valid @RequestBody VerticalConnectionRequest request) {
        long id = service.createVerticalConnection(request);
        return ResponseEntity.created(URI.create("/api/admin/edges/" + id)).body(new IdResponse(id));
    }
}
