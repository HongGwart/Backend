package com.honggwart.map.domain.routing.api;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import com.honggwart.map.global.exception.ErrorResponse;

import java.util.List;
import java.util.Set;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.honggwart.map.global.exception.CustomException;
import com.honggwart.map.global.exception.ErrorCode;
import com.honggwart.map.domain.routing.dto.response.RouteResponse;
import com.honggwart.map.domain.routing.domain.RouteResult;
import com.honggwart.map.domain.routing.application.RouteService;
import com.honggwart.map.domain.routing.domain.RoutingMode;

/**
 * 길찾기 API (API.md §2).
 *
 * <p>출발·도착은 {@code nodeId}로만 지정한다. 좌표를 출발점으로 받는 파라미터는 두지 않는다 —
 * 현재 위치 출발은 미제공으로 확정됐다(SPEC_ALIGNMENT.md §5-3).
 */
@Tag(name = "길찾기")
@ApiResponse(responseCode = "default", description = "오류 응답",
        content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
@RestController
public class RouteController {

    private final RouteService routeService;

    public RouteController(RouteService routeService) {
        this.routeService = routeService;
    }

    /**
     * @param mode 생략하면 3개 모드를 전부 계산해 반환한다. 지정하면 그 모드 하나만 반환하되
     *             <b>여전히 배열</b>이다.
     */
    @Operation(summary = "출발·도착 노드 간 경로 조회",
            description = "mode를 생략하면 세 모드의 경로 후보를 반환합니다. 일부 모드만 경로가 있으면 200, 모든 모드에서 경로가 없으면 404입니다.")
    @ApiResponse(responseCode = "200", description = "조회 또는 처리 성공")
    @GetMapping("/api/route")
    public RouteResponse route(
            @Parameter(description = "출발 노드 ID") @RequestParam("fromNodeId") long fromNodeId,
            @Parameter(description = "도착 노드 ID") @RequestParam("toNodeId") long toNodeId,
            @RequestParam(value = "mode", required = false) RoutingMode mode) {

        Set<RoutingMode> modes = mode == null ? Set.of() : Set.of(mode);
        List<RouteResult> results = routeService.route(fromNodeId, toNodeId, modes);

        // 일부 모드만 실패하면 200이고 성립한 후보만 담긴다. 전 모드 실패일 때만 404다.
        if (results.isEmpty()) {
            throw new CustomException(ErrorCode.ROUTE_NOT_FOUND,
                    "경로를 찾을 수 없습니다: %d → %d".formatted(fromNodeId, toNodeId));
        }
        return RouteResponse.from(results);
    }
}
