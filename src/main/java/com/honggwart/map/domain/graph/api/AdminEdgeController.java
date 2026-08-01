package com.honggwart.map.domain.graph.api;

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
import com.honggwart.map.domain.graph.application.AdminEdgeService;
import com.honggwart.map.domain.graph.domain.Edge;
import com.honggwart.map.domain.graph.dto.request.EdgeCreateRequest;

import jakarta.validation.Valid;

/**
 * 간선 관리자 API (API.md §3).
 *
 * <p><b>⚠️ 인증이 없다 — 1차 프로토타입 한정이다.</b>
 */
@RestController
@RequestMapping("/api/admin/edges")
public class AdminEdgeController {

    private final AdminEdgeService adminEdgeService;

    public AdminEdgeController(AdminEdgeService adminEdgeService) {
        this.adminEdgeService = adminEdgeService;
    }

    @PostMapping
    public ResponseEntity<IdResponse> createEdge(@Valid @RequestBody EdgeCreateRequest request) {
        Edge saved = save(null, request);
        return ResponseEntity.created(URI.create("/api/admin/edges/" + saved.getId()))
                .body(new IdResponse(saved.getId()));
    }

    @PutMapping("/{id}")
    public IdResponse updateEdge(@PathVariable("id") long id,
                                 @Valid @RequestBody EdgeCreateRequest request) {
        return new IdResponse(save(id, request).getId());
    }

    @DeleteMapping("/{id}")
    public ResponseEntity<Void> deleteEdge(@PathVariable("id") long id) {
        adminEdgeService.deleteEdge(id);
        return ResponseEntity.noContent().build();
    }

    private Edge save(Long id, EdgeCreateRequest request) {
        return adminEdgeService.saveEdge(
                id,
                request.fromNodeId(), request.toNodeId(),
                request.weight(), request.edgeType(),
                request.isIndoor(), request.bidirectionalOrDefault(),
                request.properties());
    }
}
