package com.honggwart.map.domain.routing.dto.response;

import java.util.List;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.honggwart.map.domain.routing.domain.instruction.RouteStep;
import com.honggwart.map.domain.routing.domain.RouteResult;

/**
 * {@code GET /api/route} 응답 (API.md §2).
 *
 * <p><b>항상 배열이다.</b> {@code mode}를 지정해 하나만 받을 때도 길이 1의 배열이므로
 * 클라이언트에 파싱 분기가 필요 없다.
 *
 * <p>도메인 {@link RouteResult}와 따로 두는 이유는 JSON 계약이 도메인 모델과 형태가 다르기
 * 때문이다 — {@code polylineRange}는 객체가 아니라 <b>배열</b> {@code [start, end]}이고,
 * {@code meta}는 FLOOR_CHANGE에만 나타난다.
 */
public record RouteResponse(List<RouteDto> routes) {

    public static RouteResponse from(List<RouteResult> results) {
        return new RouteResponse(results.stream().map(RouteDto::from).toList());
    }

    public record RouteDto(
            String mode,
            SummaryDto summary,
            EndpointDto from,
            EndpointDto to,
            List<PolylinePointDto> polyline,
            List<StepDto> steps
    ) {
        static RouteDto from(RouteResult result) {
            return new RouteDto(
                    result.mode().name(),
                    SummaryDto.from(result.summary()),
                    EndpointDto.from(result.from()),
                    EndpointDto.from(result.to()),
                    result.polyline().stream().map(PolylinePointDto::from).toList(),
                    result.steps().stream().map(StepDto::from).toList());
        }
    }

    public record SummaryDto(
            double distanceMeters,
            long durationSeconds,
            int floorChanges,
            BoundDto bound,
            FeaturesDto features
    ) {
        static SummaryDto from(RouteResult.Summary summary) {
            return new SummaryDto(
                    summary.distanceMeters(),
                    summary.durationSeconds(),
                    summary.floorChanges(),
                    new BoundDto(summary.bound().minLat(), summary.bound().minLng(),
                            summary.bound().maxLat(), summary.bound().maxLng()),
                    new FeaturesDto(summary.features().stairs(), summary.features().elevators(),
                            summary.features().doors(), summary.features().crosswalks()));
        }
    }

    public record BoundDto(double minLat, double minLng, double maxLat, double maxLng) {
    }

    public record FeaturesDto(int stairs, int elevators, int doors, int crosswalks) {
    }

    /**
     * @param name 검색 노드의 표시명, {@code lat}·{@code lng}도 <b>검색 노드</b>의 좌표다
     *             (Naver {@code summary.ways[]} 대응).
     */
    public record EndpointDto(long nodeId, String name, double lat, double lng,
                              long usedNodeId, String entranceName, boolean multiEntrance) {
        static EndpointDto from(RouteResult.Endpoint endpoint) {
            return new EndpointDto(endpoint.nodeId(), endpoint.name(), endpoint.lat(), endpoint.lng(),
                    endpoint.usedNodeId(), endpoint.entranceName(), endpoint.multiEntrance());
        }
    }

    public record PolylinePointDto(double lat, double lng, String floor, int floorOrder, boolean indoor) {
        static PolylinePointDto from(RouteResult.PolylinePoint point) {
            return new PolylinePointDto(point.lat(), point.lng(), point.floor(), point.floorOrder(), point.indoor());
        }
    }

    /**
     * @param bearing       진행 방위. 수직 이동 step과 출발지 = 목적지일 때 null이며, 그때도
     *                      {@code road}·{@code landmark}처럼 <b>필드는 null로 내보낸다</b>.
     * @param polylineRange {@code [start, end]} — 객체가 아니라 배열이다(API.md §2 예시).
     * @param meta          FLOOR_CHANGE에만 존재하므로 null이면 필드 자체를 내보내지 않는다.
     *                      반면 {@code road}·{@code landmark}는 계약상 null로 노출된다.
     */
    public record StepDto(
            String type,
            String instruction,
            double lat,
            double lng,
            Double bearing,
            double distanceMeters,
            long durationSeconds,
            List<Integer> polylineRange,
            ContextDto context,
            @JsonInclude(JsonInclude.Include.NON_NULL) FloorChangeMetaDto meta,
            String road,
            LandmarkDto landmark
    ) {
        static StepDto from(RouteStep step) {
            return new StepDto(
                    step.type().name(),
                    step.instruction(),
                    step.lat(),
                    step.lng(),
                    step.bearing(),
                    step.distanceMeters(),
                    step.durationSeconds(),
                    List.of(step.polylineRange().start(), step.polylineRange().end()),
                    new ContextDto(step.context().indoor(), step.context().buildingNodeId(),
                            step.context().buildingName(), step.context().floor(), step.context().floorOrder()),
                    step.meta() == null ? null : new FloorChangeMetaDto(
                            step.meta().fromFloor(), step.meta().toFloor(),
                            step.meta().fromFloorOrder(), step.meta().toFloorOrder(), step.meta().transport().name()),
                    step.road(),
                    step.landmark() == null ? null : new LandmarkDto(
                            step.landmark().nodeId(), step.landmark().name(),
                            step.landmark().lat(), step.landmark().lng()));
        }
    }

    public record ContextDto(boolean indoor, Long buildingNodeId, String buildingName, String floor, int floorOrder) {
    }

    public record FloorChangeMetaDto(String fromFloor, String toFloor,
                                     int fromFloorOrder, int toFloorOrder, String transport) {
    }

    public record LandmarkDto(Long nodeId, String name, double lat, double lng) {
    }
}
