package com.honggwart.map.domain.node.api;

import java.net.URI;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.honggwart.map.domain.common.dto.IdResponse;
import com.honggwart.map.domain.node.application.AdminNodeService;
import com.honggwart.map.domain.node.domain.Node;
import com.honggwart.map.domain.node.domain.NodeAlias;
import com.honggwart.map.domain.node.dto.request.AliasCreateRequest;
import com.honggwart.map.domain.node.dto.request.NodeCreateRequest;

import jakarta.validation.Valid;

/**
 * 노드·별칭 관리자 API (API.md §3).
 *
 * <p><b>⚠️ 인증이 없다 — 1차 프로토타입 한정이다.</b> 실제 사용자에게 공개 가능한 환경에서는
 * 반드시 인증 미들웨어를 거쳐야 한다. 지금은 라우트만 마련해 두는 단계다.
 *
 * <p>컨트롤러는 얇다. 쓰기와 동기화 이벤트 발행은 전부 {@link AdminNodeService}가 맡는다 —
 * 리포지토리를 직접 호출하면 ES 색인과 인메모리 그래프가 갱신되지 않아 DB와 조용히 어긋난다.
 */
@RestController
@RequestMapping("/api/admin/nodes")
public class AdminNodeController {

    private final AdminNodeService adminNodeService;

    public AdminNodeController(AdminNodeService adminNodeService) {
        this.adminNodeService = adminNodeService;
    }

    // ── Node ────────────────────────────────────────────────────────────────

    @PostMapping
    public ResponseEntity<IdResponse> createNode(@Valid @RequestBody NodeCreateRequest request) {
        Node saved = save(null, request);
        return ResponseEntity.created(URI.create("/api/nodes/" + saved.getId()))
                .body(new IdResponse(saved.getId()));
    }

    @PutMapping("/{id}")
    public IdResponse updateNode(@PathVariable("id") long id,
                                 @Valid @RequestBody NodeCreateRequest request) {
        return new IdResponse(save(id, request).getId());
    }

    @DeleteMapping("/{id}")
    public ResponseEntity<Void> deleteNode(@PathVariable("id") long id) {
        adminNodeService.deleteNode(id);
        return ResponseEntity.noContent().build();
    }

    private Node save(Long id, NodeCreateRequest request) {
        return adminNodeService.saveNode(
                id,
                request.name(),
                request.lat(), request.lng(), request.floorOrDefault(), request.floorOrderOrDefault(),
                request.parentNodeId(),
                request.nodeType(),
                request.searchableOrDefault(),
                request.roomNumber(),
                request.properties());
    }

    // ── NodeAlias ───────────────────────────────────────────────────────────

    @PostMapping("/{id}/aliases")
    public ResponseEntity<IdResponse> addAlias(@PathVariable("id") long nodeId,
                                               @Valid @RequestBody AliasCreateRequest request) {
        NodeAlias saved = adminNodeService.addAlias(nodeId, request.alias());
        return ResponseEntity.created(URI.create("/api/nodes/" + nodeId))
                .body(new IdResponse(saved.getId()));
    }

    @DeleteMapping("/{id}/aliases/{aliasId}")
    public ResponseEntity<Void> removeAlias(@PathVariable("id") long nodeId,
                                            @PathVariable("aliasId") long aliasId) {
        adminNodeService.removeAlias(nodeId, aliasId);
        return ResponseEntity.noContent().build();
    }
}
