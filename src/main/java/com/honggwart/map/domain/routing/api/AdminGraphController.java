package com.honggwart.map.domain.routing.api;

import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.honggwart.map.domain.routing.application.GraphRegistry;
import com.honggwart.map.domain.routing.dto.response.GraphReloadResponse;

/**
 * 그래프 운영 API (API.md §3).
 *
 * <p><b>⚠️ 인증이 없다 — 1차 프로토타입 한정이다.</b>
 */
@RestController
@RequestMapping("/api/admin/graph")
public class AdminGraphController {

    private final GraphRegistry graphRegistry;

    public AdminGraphController(GraphRegistry graphRegistry) {
        this.graphRegistry = graphRegistry;
    }

    /** 그래프 수동 재빌드. 평소에는 커밋 후 이벤트가 자동으로 부르므로 복구용이다. */
    @PostMapping("/reload")
    public GraphReloadResponse reloadGraph() {
        graphRegistry.reload();
        return new GraphReloadResponse(
                graphRegistry.snapshot().nodeCount(), graphRegistry.snapshot().edgeCount());
    }
}
