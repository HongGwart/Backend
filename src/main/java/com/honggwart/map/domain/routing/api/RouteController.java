package com.honggwart.map.domain.routing.api;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import com.honggwart.map.global.exception.ErrorResponse;

import java.util.Set;
import java.util.UUID;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.honggwart.map.domain.routing.dto.response.RouteResponse;
import com.honggwart.map.domain.routing.domain.EndpointReference;
import com.honggwart.map.domain.routing.application.RouteService;
import com.honggwart.map.domain.routing.domain.RoutingMode;

/**
 * 길찾기 API (API.md §2).
 *
 * <p>각 끝점은 기존 nodeId 또는 명시적인 placeId를 사용한다. 좌표 출발은 제공하지 않는다.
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
    @Operation(summary = "출발·도착 장소 또는 노드 간 경로 조회",
            description = "각 끝점은 nodeId 또는 placeId 중 정확히 하나를 지정합니다. 같은 장소는 거리·시간 0과 빈 routes 배열로 성공합니다. "
                    + "다른 장소는 mode 생략 시 세 모드 후보를 반환하며 모든 모드에서 경로가 없으면 404입니다. 장소 ID는 장소 기능 활성화 후 사용할 수 있습니다.")
    @ApiResponse(responseCode = "200", description = "조회 또는 처리 성공")
    @GetMapping("/api/route")
    public RouteResponse route(
            @Parameter(description = "출발 노드 ID. fromPlaceId와 동시에 지정할 수 없습니다.")
            @RequestParam(value = "fromNodeId", required = false) Long fromNodeId,
            @Parameter(description = "도착 노드 ID. toPlaceId와 동시에 지정할 수 없습니다.")
            @RequestParam(value = "toNodeId", required = false) Long toNodeId,
            @Parameter(description = "출발 장소 ID")
            @RequestParam(value = "fromPlaceId", required = false) UUID fromPlaceId,
            @Parameter(description = "도착 장소 ID")
            @RequestParam(value = "toPlaceId", required = false) UUID toPlaceId,
            @RequestParam(value = "mode", required = false) RoutingMode mode) {

        Set<RoutingMode> modes = mode == null ? Set.of() : Set.of(mode);
        return RouteResponse.from(routeService.route(
                new EndpointReference(fromNodeId, fromPlaceId), new EndpointReference(toNodeId, toPlaceId), modes));
    }
}
