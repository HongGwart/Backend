package com.honggwart.map.domain.layer.api;

import com.honggwart.map.domain.layer.application.GraphTransferService;
import com.honggwart.map.domain.layer.dto.GraphTransferDtos.*;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/admin/graph-transfers")
@Tag(name = "그래프 이전")
@SecurityRequirement(name = "adminApiKey")
public class GraphTransferController {
    private final GraphTransferService service;
    public GraphTransferController(GraphTransferService service) { this.service = service; }

    @GetMapping("/candidates")
    @Operation(summary = "이전 후보 조회", description = "layerId를 생략하면 레이어 없는 데이터만 조회합니다.")
    public Candidates candidates(@RequestParam(required = false) Long layerId) {
        return service.candidates(layerId);
    }

    @PostMapping("/preview")
    @Operation(summary = "공용 레이어 이전 미리보기", description = "선택 노드의 연결 간선을 포함하며 DB를 변경하지 않습니다.")
    public Preview preview(@Valid @RequestBody Request request) { return service.preview(request); }

    @PostMapping
    @Operation(summary = "검토한 그래프 이전 실행", description = "미리보기 토큰과 모든 관련 revision이 일치해야 전체 변경을 원자적으로 실행합니다.")
    public Preview execute(@Valid @RequestBody Request request) { return service.execute(request); }
}
