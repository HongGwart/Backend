package com.honggwart.map.domain.routing.dto.response;

import java.util.List;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.honggwart.map.domain.routing.domain.instruction.RouteStep;
import com.honggwart.map.domain.routing.domain.RouteResult;

import io.swagger.v3.oas.annotations.media.Schema;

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
@Schema(description = "길찾기 응답")
public record RouteResponse(
        @Schema(description = "경로 후보 목록. SHORTEST → INDOOR_PREFERRED → STAIR_AVOIDANCE 순서로 고정된다. "
                + "경로가 없는 모드는 빠지고, mode를 지정해도 길이 1의 배열이다.")
        List<RouteDto> routes
) {

    public static RouteResponse from(List<RouteResult> results) {
        return new RouteResponse(results.stream().map(RouteDto::from).toList());
    }

    @Schema(description = "경로 후보 하나")
    public record RouteDto(
            @Schema(description = "이 후보를 만든 라우팅 모드",
                    allowableValues = {"SHORTEST", "INDOOR_PREFERRED", "STAIR_AVOIDANCE"})
            String mode,
            @Schema(description = "경로 요약")
            SummaryDto summary,
            @Schema(description = "출발 지점")
            EndpointDto from,
            @Schema(description = "도착 지점")
            EndpointDto to,
            @Schema(description = "지도에 그릴 경로 좌표열. 경로가 지나는 노드를 순서대로 모두 담는다.")
            List<PolylinePointDto> polyline,
            @Schema(description = "안내 step 목록. 출발·회전·건물 출입·층 이동·도착처럼 안내가 필요한 지점만 담으며, "
                    + "step들의 polylineRange가 polyline 전체를 빈틈없이 나눈다.")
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

    @Schema(description = "경로 요약")
    public record SummaryDto(
            @Schema(description = "총 거리(m). 모드별 가중치를 적용하기 전 간선 거리의 합이다.")
            double distanceMeters,
            @Schema(description = "예상 보행 시간(초). 총 거리를 1.2m/s로 나눠 반올림한다.")
            long durationSeconds,
            @Schema(description = "층 이동 안내 횟수(FLOOR_CHANGE step 수). 1층에서 5층까지 계단으로 한 번에 오르면 1이다.")
            int floorChanges,
            @Schema(description = "전체 거리 중 실내 간선 거리의 비율(%). 정수로 반올림하며, 거리가 0이면 0이다.")
            int indoorPercent,
            @Schema(description = "경로의 엘리베이터 중 하나라도 혼잡 시간대에 도착하면 true. "
                    + "혼잡 시간대는 평일 9시~18시 각 정각의 10분 전부터 정각 직전까지(8:50~9:00, …, 17:50~18:00)이고, "
                    + "요청 시각에 엘리베이터까지의 보행 시간을 더한 도착 예상 시각으로 판정한다. 경로 탐색에는 반영하지 않는다.")
            boolean elevatorCongested,
            @Schema(description = "polyline 전체를 감싸는 영역. 지도 초기 줌·중심 맞춤에 쓴다.")
            BoundDto bound,
            @Schema(description = "경로가 지나는 시설별 간선 수")
            FeaturesDto features
    ) {
        static SummaryDto from(RouteResult.Summary summary) {
            return new SummaryDto(
                    summary.distanceMeters(),
                    summary.durationSeconds(),
                    summary.floorChanges(),
                    summary.indoorPercent(),
                    summary.elevatorCongested(),
                    new BoundDto(summary.bound().minLat(), summary.bound().minLng(),
                            summary.bound().maxLat(), summary.bound().maxLng()),
                    new FeaturesDto(summary.features().stairs(), summary.features().elevators(),
                            summary.features().doors(), summary.features().crosswalks()));
        }
    }

    @Schema(description = "경로 전체를 감싸는 위경도 영역")
    public record BoundDto(
            @Schema(description = "최소 위도") double minLat,
            @Schema(description = "최소 경도") double minLng,
            @Schema(description = "최대 위도") double maxLat,
            @Schema(description = "최대 경도") double maxLng
    ) {
    }

    @Schema(description = "경로가 지나는 시설별 간선 수")
    public record FeaturesDto(
            @Schema(description = "계단(STAIR) 간선 수") int stairs,
            @Schema(description = "엘리베이터(ELEVATOR) 간선 수") int elevators,
            @Schema(description = "출입문(DOOR) 간선 수. 건물 출입 횟수와 같지 않다.") int doors,
            @Schema(description = "횡단보도 표시(properties.crosswalk = true)가 있는 간선 수") int crosswalks
    ) {
    }

    @Schema(description = "출발·도착 지점. name·lat·lng는 usedNodeId가 아니라 요청한 nodeId 기준이다.")
    public record EndpointDto(
            @Schema(description = "요청한 노드 ID(fromNodeId 또는 toNodeId)")
            long nodeId,
            @Schema(description = "nodeId 노드의 표시명. display_name이 없으면 name이다.")
            String name,
            @Schema(description = "nodeId 노드의 위도")
            double lat,
            @Schema(description = "nodeId 노드의 경도")
            double lng,
            @Schema(description = "경로가 실제로 출발·도착한 노드 ID. nodeId가 SYMBOLIC(건물 등)이면 그 자손 중 하나이고, "
                    + "아니면 nodeId와 같다.")
            long usedNodeId,
            @Schema(description = "usedNodeId가 출입구(ENTRANCE)일 때 그 이름(예: 정문). 출입구가 아니면 null이다.")
            String entranceName,
            @Schema(description = "nodeId가 출입구(ENTRANCE) 자손을 2개 이상 가지면 true")
            boolean multiEntrance
    ) {
        static EndpointDto from(RouteResult.Endpoint endpoint) {
            return new EndpointDto(endpoint.nodeId(), endpoint.name(), endpoint.lat(), endpoint.lng(),
                    endpoint.usedNodeId(), endpoint.entranceName(), endpoint.multiEntrance());
        }
    }

    @Schema(description = "경로 좌표 한 점")
    public record PolylinePointDto(
            @Schema(description = "위도")
            double lat,
            @Schema(description = "경도")
            double lng,
            @Schema(description = "층 표기(예: \"1\", \"B1\", \"L\"). 공용 경로(SHARED_PATHS) 레이어의 노드는 null이다.")
            String floor,
            @Schema(description = "층의 위아래 순서를 나타내는 정수. floor가 null이면 0이며, 이때 0은 실제 층이나 높이를 뜻하지 않는다.")
            int floorOrder,
            @Schema(description = "이 점에서 다음 점까지 이어지는 구간이 실내인지 여부. 마지막 점은 직전 값을 그대로 쓴다.")
            boolean indoor
    ) {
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
    @Schema(description = "안내 step 하나")
    public record StepDto(
            @Schema(description = "안내 종류",
                    allowableValues = {"DEPART", "TURN_LEFT", "TURN_RIGHT", "ENTER_BUILDING", "EXIT_BUILDING",
                            "FLOOR_CHANGE", "ARRIVE"})
            String type,
            @Schema(description = "사용자에게 보여 줄 안내 문구")
            String instruction,
            @Schema(description = "step이 시작하는 지점의 위도. polyline[polylineRange[0]]과 같은 점이다.")
            double lat,
            @Schema(description = "step이 시작하는 지점의 경도. polyline[polylineRange[0]]과 같은 점이다.")
            double lng,
            @Schema(description = "step 첫 구간(ARRIVE는 마지막 구간)의 진행 방위(도). 정북이 0이고 시계 방향으로 증가하는 [0, 360) 값이며 "
                    + "소수점 첫째 자리까지 반올림한다. 기준 구간이 계단·엘리베이터이거나 출발지와 도착지가 같으면 null이다.")
            Double bearing,
            @Schema(description = "이 step이 덮는 구간의 거리(m)")
            double distanceMeters,
            @Schema(description = "이 step이 덮는 구간의 예상 보행 시간(초)")
            long durationSeconds,
            @Schema(description = "이 step이 덮는 polyline 인덱스 [start, end]. end는 다음 step의 start와 같다. "
                    + "같은 지점에서 step이 연달아 나오면 앞 step은 [i, i]이고 거리는 0이다.",
                    example = "[0, 2]")
            List<Integer> polylineRange,
            @Schema(description = "이 step 동안 표시할 지도 정보")
            ContextDto context,
            @Schema(description = "층 이동 정보. FLOOR_CHANGE에만 있고 다른 step에는 필드가 없다.")
            @JsonInclude(JsonInclude.Include.NON_NULL) FloorChangeMetaDto meta,
            @Schema(description = "실외는 도로명, 실내는 복도명. 없으면 null이다.")
            String road,
            @Schema(description = "step 구간 안이나 바로 옆의 랜드마크. 없으면 null이다.")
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
                            step.meta().fromFloorOrder(), step.meta().toFloorOrder(), step.meta().transport().name(),
                            step.meta().congested()),
                    step.road(),
                    step.landmark() == null ? null : new LandmarkDto(
                            step.landmark().nodeId(), step.landmark().name(),
                            step.landmark().lat(), step.landmark().lng()));
        }
    }

    @Schema(description = "step 동안 표시할 지도. buildingNodeId가 있으면 그 건물 floor 층의 평면도를 겹쳐 보여 준다.")
    public record ContextDto(
            @Schema(description = "step 첫 구간이 실내인지 여부")
            boolean indoor,
            @Schema(description = "평면도를 보여 줄 건물 노드 ID. step 첫 구간이 한 건물 안의 실내 구간일 때만 값이 있고, "
                    + "그 밖에는 null이다.")
            Long buildingNodeId,
            @Schema(description = "buildingNodeId 건물의 이름. buildingNodeId가 null이면 null이다.")
            String buildingName,
            @Schema(description = "평면도 층 표기. step 시작 노드의 층이며, FLOOR_CHANGE는 도착 층이다. "
                    + "공용 구간(공용 경로 레이어에 속하거나, 출입구와 실외 노드처럼 양 끝 노드의 소속 건물이 다른 구간)에서는 null이다. "
                    + "실외 구간의 값은 평면도 키가 아닌 참고값이다.")
            String floor,
            @Schema(description = "floor의 순서값. floor가 null이면 0이며, 이때 0은 실제 층을 뜻하지 않는다.")
            int floorOrder
    ) {
    }

    @Schema(description = "층 이동 정보")
    public record FloorChangeMetaDto(
            @Schema(description = "출발 층 표기. 공용 구간의 계단·엘리베이터처럼 건물 층을 비교할 수 없으면 null이다.")
            String fromFloor,
            @Schema(description = "도착 층 표기. 공용 구간의 계단·엘리베이터처럼 건물 층을 비교할 수 없으면 null이다.")
            String toFloor,
            @Schema(description = "출발 층 순서값. 층을 비교할 수 없으면 0이다.")
            int fromFloorOrder,
            @Schema(description = "도착 층 순서값. 층을 비교할 수 없으면 0이다.")
            int toFloorOrder,
            @Schema(description = "이동 수단", allowableValues = {"STAIR", "ELEVATOR"})
            String transport,
            @Schema(description = "엘리베이터 도착 예상 시각이 혼잡 시간대이면 true. 계단이면 항상 false다. "
                    + "판정 규칙은 summary.elevatorCongested와 같다.")
            boolean congested
    ) {
    }

    @Schema(description = "랜드마크")
    public record LandmarkDto(
            @Schema(description = "랜드마크 노드 ID") Long nodeId,
            @Schema(description = "랜드마크 이름") String name,
            @Schema(description = "위도") double lat,
            @Schema(description = "경도") double lng
    ) {
    }
}
