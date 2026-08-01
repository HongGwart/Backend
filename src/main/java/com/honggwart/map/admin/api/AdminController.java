package com.honggwart.map.admin.api;

import java.net.URI;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.honggwart.map.admin.api.dto.AdminRequests.AliasRequest;
import com.honggwart.map.admin.api.dto.AdminRequests.EdgeRequest;
import com.honggwart.map.admin.api.dto.AdminRequests.FacilityRequest;
import com.honggwart.map.admin.api.dto.AdminRequests.NodeRequest;
import com.honggwart.map.admin.service.NodeCommandService;
import com.honggwart.map.domain.facility.domain.Facility;
import com.honggwart.map.domain.graph.domain.Edge;
import com.honggwart.map.domain.node.domain.Node;
import com.honggwart.map.domain.node.domain.NodeAlias;
import com.honggwart.map.domain.routing.application.GraphRegistry;
import com.honggwart.map.domain.search.application.NodeIndexer;

import jakarta.validation.Valid;

/**
 * 관리자 API (API.md §3).
 *
 * <p><b>⚠️ 인증이 없다 — 1차 프로토타입 한정이다.</b> 실제 사용자에게 공개 가능한 환경에서는
 * 반드시 인증 미들웨어를 거쳐야 한다. 지금은 라우트만 마련해 두는 단계다.
 *
 * <p>컨트롤러는 얇다. 쓰기와 동기화 이벤트 발행은 전부 {@link NodeCommandService}가 맡는다 —
 * 리포지토리를 직접 호출하면 ES 색인과 인메모리 그래프가 갱신되지 않아 DB와 조용히 어긋난다.
 */
@RestController
@RequestMapping("/api/admin")
public class AdminController {

    private final NodeCommandService nodeCommandService;
    private final GraphRegistry graphRegistry;
    private final NodeIndexer nodeIndexer;

    public AdminController(NodeCommandService nodeCommandService,
                           GraphRegistry graphRegistry,
                           NodeIndexer nodeIndexer) {
        this.nodeCommandService = nodeCommandService;
        this.graphRegistry = graphRegistry;
        this.nodeIndexer = nodeIndexer;
    }

    // ── Node ────────────────────────────────────────────────────────────────

    @PostMapping("/nodes")
    public ResponseEntity<IdResponse> createNode(@Valid @RequestBody NodeRequest request) {
        Node saved = save(null, request);
        return ResponseEntity.created(URI.create("/api/nodes/" + saved.getId()))
                .body(new IdResponse(saved.getId()));
    }

    @PutMapping("/nodes/{id}")
    public IdResponse updateNode(@PathVariable("id") long id, @Valid @RequestBody NodeRequest request) {
        return new IdResponse(save(id, request).getId());
    }

    @DeleteMapping("/nodes/{id}")
    public ResponseEntity<Void> deleteNode(@PathVariable("id") long id) {
        nodeCommandService.deleteNode(id);
        return ResponseEntity.noContent().build();
    }

    private Node save(Long id, NodeRequest request) {
        return nodeCommandService.saveNode(
                id,
                request.name(),
                request.lat(), request.lng(), request.floorOrDefault(),
                request.parentNodeId(),
                request.nodeType(),
                request.searchableOrDefault(),
                request.roomNumber(),
                request.properties());
    }

    // ── NodeAlias ───────────────────────────────────────────────────────────

    @PostMapping("/nodes/{id}/aliases")
    public ResponseEntity<IdResponse> addAlias(@PathVariable("id") long nodeId,
                                               @Valid @RequestBody AliasRequest request) {
        NodeAlias saved = nodeCommandService.addAlias(nodeId, request.alias());
        return ResponseEntity.created(URI.create("/api/nodes/" + nodeId))
                .body(new IdResponse(saved.getId()));
    }

    @DeleteMapping("/nodes/{id}/aliases/{aliasId}")
    public ResponseEntity<Void> removeAlias(@PathVariable("id") long nodeId,
                                            @PathVariable("aliasId") long aliasId) {
        nodeCommandService.removeAlias(nodeId, aliasId);
        return ResponseEntity.noContent().build();
    }

    // ── Edge ────────────────────────────────────────────────────────────────

    @PostMapping("/edges")
    public ResponseEntity<IdResponse> createEdge(@Valid @RequestBody EdgeRequest request) {
        Edge saved = save(null, request);
        return ResponseEntity.created(URI.create("/api/admin/edges/" + saved.getId()))
                .body(new IdResponse(saved.getId()));
    }

    @PutMapping("/edges/{id}")
    public IdResponse updateEdge(@PathVariable("id") long id, @Valid @RequestBody EdgeRequest request) {
        return new IdResponse(save(id, request).getId());
    }

    @DeleteMapping("/edges/{id}")
    public ResponseEntity<Void> deleteEdge(@PathVariable("id") long id) {
        nodeCommandService.deleteEdge(id);
        return ResponseEntity.noContent().build();
    }

    private Edge save(Long id, EdgeRequest request) {
        return nodeCommandService.saveEdge(
                id,
                request.fromNodeId(), request.toNodeId(),
                request.weight(), request.edgeType(),
                request.isIndoor(), request.bidirectionalOrDefault(),
                request.properties());
    }

    // ── Facility ────────────────────────────────────────────────────────────

    @PostMapping("/facilities")
    public ResponseEntity<IdResponse> createFacility(@Valid @RequestBody FacilityRequest request) {
        Facility saved = save(null, request);
        return ResponseEntity.created(URI.create("/api/admin/facilities/" + saved.getId()))
                .body(new IdResponse(saved.getId()));
    }

    @PutMapping("/facilities/{id}")
    public IdResponse updateFacility(@PathVariable("id") long id,
                                     @Valid @RequestBody FacilityRequest request) {
        return new IdResponse(save(id, request).getId());
    }

    @DeleteMapping("/facilities/{id}")
    public ResponseEntity<Void> deleteFacility(@PathVariable("id") long id) {
        nodeCommandService.deleteFacility(id);
        return ResponseEntity.noContent().build();
    }

    private Facility save(Long id, FacilityRequest request) {
        return nodeCommandService.saveFacility(
                id, request.nodeId(), request.category(),
                request.onCampusOrDefault(), request.properties());
    }

    // ── 운영 작업 ────────────────────────────────────────────────────────────

    /** 그래프 수동 재빌드. 평소에는 커밋 후 이벤트가 자동으로 부르므로 복구용이다. */
    @PostMapping("/graph/reload")
    public GraphReloadResponse reloadGraph() {
        graphRegistry.reload();
        return new GraphReloadResponse(
                graphRegistry.snapshot().nodeCount(), graphRegistry.snapshot().edgeCount());
    }

    /** ES 전체 재색인. 토큰 규칙이 바뀌었거나 색인이 깨졌을 때 쓴다(SEARCH.md §6). */
    @PostMapping("/index/reindex")
    public ReindexResponse reindex() {
        return new ReindexResponse(nodeIndexer.reindexAll());
    }

    public record IdResponse(long id) {
    }

    public record GraphReloadResponse(int nodes, int edges) {
    }

    public record ReindexResponse(int indexed) {
    }
}
