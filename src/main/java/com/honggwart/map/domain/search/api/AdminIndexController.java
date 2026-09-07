package com.honggwart.map.domain.search.api;

import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.honggwart.map.domain.search.application.NodeIndexer;
import com.honggwart.map.domain.search.dto.response.ReindexResponse;

/**
 * 색인 운영 API (API.md §3).
 *
 * <p><b>⚠️ 인증이 없다 — 1차 프로토타입 한정이다.</b>
 */
@RestController
@RequestMapping("/api/admin/index")
public class AdminIndexController {

    private final NodeIndexer nodeIndexer;

    public AdminIndexController(NodeIndexer nodeIndexer) {
        this.nodeIndexer = nodeIndexer;
    }

    /** ES 전체 재색인. 토큰 규칙이 바뀌었거나 색인이 깨졌을 때 쓴다(SEARCH.md §6). */
    @PostMapping("/reindex")
    public ReindexResponse reindex() {
        return new ReindexResponse(nodeIndexer.reindexAll());
    }
}
