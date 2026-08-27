package com.honggwart.map.domain.routing.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.within;

import java.util.List;
import java.util.Set;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import com.honggwart.map.global.exception.CustomException;
import com.honggwart.map.global.exception.ErrorCode;
import com.honggwart.map.domain.routing.domain.instruction.RouteStep;
import com.honggwart.map.domain.routing.domain.instruction.StepType;
import com.honggwart.map.helper.IntegrationTest;
import com.honggwart.map.domain.routing.domain.RouteResult;
import com.honggwart.map.domain.routing.domain.RoutingMode;

/**
 * ROUTING.md "검증 &gt; 통합 테스트"의 RouteIntegrationTest · MultiRouteTest · MultiEntranceTest.
 */
class RouteServiceTest extends IntegrationTest {

    private static final long 공학관 = 1L;
    private static final long 본관 = 2L;
    private static final long 학생회관 = 3L;
    private static final long 공학관_101호 = 103L;
    private static final long 공학관_501호 = 101L;
    private static final long 학생회관_카페 = 201L;
    private static final long 교외상점 = 203L;

    @Autowired
    private RouteService routeService;

    @Nested
    @DisplayName("RouteIntegrationTest — 후보 구조")
    class RouteIntegration {

        @Test
        @DisplayName("polyline은 경로의 모든 노드를 담고 각 점이 좌표·층·indoor를 갖는다")
        void polylineCarriesEveryNode() {
            RouteResult route = routeService
                    .route(공학관_101호, 학생회관_카페, Set.of(RoutingMode.SHORTEST)).getFirst();

            assertThat(route.polyline()).hasSize(9);   // 103 → 401 → 12 → 307 → 309 → 305 → 31 → 601 → 201
            assertThat(route.polyline()).allSatisfy(point -> {
                assertThat(point.lat()).isBetween(37.55, 37.56);
                assertThat(point.lng()).isBetween(126.92, 126.93);
            });
            // 첫 구간은 실내(103 → 401 복도), 마지막 점은 직전 값 복사.
            assertThat(route.polyline().getFirst().indoor()).isTrue();
            assertThat(route.polyline().getLast().indoor()).isTrue();
        }

        @Test
        @DisplayName("summary.distanceMeters는 가중치 적용 전 raw 합이다")
        void summaryDistanceIsRawWeightSum() {
            RouteResult shortest = routeService
                    .route(공학관_101호, 학생회관_카페, Set.of(RoutingMode.SHORTEST)).getFirst();
            RouteResult indoor = routeService
                    .route(공학관_101호, 학생회관_카페, Set.of(RoutingMode.INDOOR_PREFERRED)).getFirst();

            // 실외 경로의 탐색 비용은 배수 때문에 553이지만, 사용자에게 보이는 거리는 177이다.
            assertThat(shortest.summary().distanceMeters()).isEqualTo(177.0, within(1e-6));
            assertThat(indoor.summary().distanceMeters()).isEqualTo(185.0, within(1e-6));
        }

        @Test
        @DisplayName("summary.durationSeconds = 거리 / 1.2 m/s")
        void summaryDurationDerivedFromDistance() {
            RouteResult route = routeService
                    .route(공학관_101호, 학생회관_카페, Set.of(RoutingMode.SHORTEST)).getFirst();

            assertThat(route.summary().durationSeconds()).isEqualTo(Math.round(177.0 / 1.2));
        }

        @Test
        @DisplayName("summary.bound가 polyline 전체를 감싼다")
        void boundEnclosesPolyline() {
            RouteResult route = routeService
                    .route(공학관_101호, 학생회관_카페, Set.of(RoutingMode.SHORTEST)).getFirst();
            RouteResult.Bound bound = route.summary().bound();

            assertThat(route.polyline()).allSatisfy(point -> {
                assertThat(point.lat()).isBetween(bound.minLat(), bound.maxLat());
                assertThat(point.lng()).isBetween(bound.minLng(), bound.maxLng());
            });
            assertThat(bound.minLat()).isLessThan(bound.maxLat());
        }

        @Test
        @DisplayName("step의 lat·lng는 polyline[polylineRange[0]]과 같은 점이다")
        void stepCoordinatesAgreeWithPolyline() {
            RouteResult route = routeService
                    .route(공학관_101호, 학생회관_카페, Set.of(RoutingMode.SHORTEST)).getFirst();

            // 두 곳에 실린 같은 점이므로 어긋나면 클라이언트가 서로 다른 위치를 그리게 된다.
            assertThat(route.steps()).allSatisfy(step -> {
                RouteResult.PolylinePoint point = route.polyline().get(step.polylineRange().start());
                assertThat(step.lat()).isEqualTo(point.lat());
                assertThat(step.lng()).isEqualTo(point.lng());
            });
        }

        @Test
        @DisplayName("from·to의 name·lat·lng는 usedNodeId가 아니라 검색 노드 기준이다")
        void endpointLabelFollowsSearchedNode() {
            RouteResult route = routeService
                    .route(공학관, 학생회관_카페, Set.of(RoutingMode.SHORTEST)).getFirst();

            // 검색 노드는 SYMBOLIC 건물이고 실제 출발은 그 자손 출입구다.
            assertThat(route.from().nodeId()).isEqualTo(공학관);
            assertThat(route.from().usedNodeId()).isNotEqualTo(공학관);
            assertThat(route.from().name()).isEqualTo("공학관");
            assertThat(route.from().lat()).isEqualTo(37.55110, within(1e-9));
            assertThat(route.from().lng()).isEqualTo(126.92530, within(1e-9));
            // 출입구 좌표는 polyline의 첫 점에 이미 있으므로 여기 담지 않는다.
            assertThat(route.from().lat()).isNotEqualTo(route.polyline().getFirst().lat());

            assertThat(route.to().name()).isEqualTo("학생회관 카페");
            assertThat(route.to().lat()).isEqualTo(37.55175, within(1e-9));
        }

        @Test
        @DisplayName("summary.features는 간선 종류별 통과 횟수를 센다")
        void featuresCountEdgeTypes() {
            // 실내 계단 경로: 411 → 414 → 412 → 413 (STAIR 3개), 엘리베이터 0개
            RouteResult stairs = routeService
                    .route(공학관_101호, 공학관_501호, Set.of(RoutingMode.SHORTEST)).getFirst();
            assertThat(stairs.summary().features().stairs()).isEqualTo(3);
            assertThat(stairs.summary().features().elevators()).isZero();

            RouteResult elevator = routeService
                    .route(공학관_101호, 공학관_501호, Set.of(RoutingMode.STAIR_AVOIDANCE)).getFirst();
            assertThat(elevator.summary().features().stairs()).isZero();
            assertThat(elevator.summary().features().elevators()).isEqualTo(1);
        }

        @Test
        @DisplayName("features.crosswalks는 edge.properties.crosswalk를 센다")
        void featuresCountCrosswalks() {
            // 공학관 정문 → 학생회관: 303 → 304 구간에 횡단보도가 있다.
            RouteResult route = routeService
                    .route(공학관_101호, 학생회관_카페, Set.of(RoutingMode.SHORTEST)).getFirst();

            // 최단 경로는 후문 쪽이라 횡단보도를 지나지 않는다.
            assertThat(route.summary().features().crosswalks()).isZero();
        }

        @Test
        @DisplayName("floorChanges는 안내 횟수다 — 1층→5층 계단은 간선 3개라도 1회")
        void floorChangesCountsAnnouncements() {
            RouteResult route = routeService
                    .route(공학관_101호, 공학관_501호, Set.of(RoutingMode.SHORTEST)).getFirst();

            assertThat(route.summary().features().stairs()).isEqualTo(3);
            assertThat(route.summary().floorChanges()).isEqualTo(1);
        }

        @Test
        @DisplayName("steps 거리 합이 summary.distanceMeters와 일치한다")
        void stepDistancesMatchSummary() {
            RouteResult route = routeService
                    .route(공학관_101호, 학생회관_카페, Set.of(RoutingMode.SHORTEST)).getFirst();

            double sum = route.steps().stream().mapToDouble(RouteStep::distanceMeters).sum();
            assertThat(sum).isEqualTo(route.summary().distanceMeters(), within(1e-6));
        }

        @Test
        @DisplayName("steps는 DEPART로 시작해 ARRIVE로 끝난다")
        void stepsStartWithDepartAndEndWithArrive() {
            RouteResult route = routeService
                    .route(공학관_101호, 학생회관_카페, Set.of(RoutingMode.SHORTEST)).getFirst();

            assertThat(route.steps().getFirst().type()).isEqualTo(StepType.DEPART);
            assertThat(route.steps().getLast().type()).isEqualTo(StepType.ARRIVE);
        }
    }

    @Nested
    @DisplayName("MultiRouteTest — 모드별 후보")
    class MultiRoute {

        @Test
        @DisplayName("modes를 비우면 후보 3개가 선언 순서대로 온다")
        void emptyModesYieldsAllThreeInDeclarationOrder() {
            List<RouteResult> routes = routeService.route(공학관_101호, 공학관_501호, Set.of());

            assertThat(routes).hasSize(3);
            assertThat(routes).extracting(RouteResult::mode).containsExactly(
                    RoutingMode.SHORTEST, RoutingMode.INDOOR_PREFERRED, RoutingMode.STAIR_AVOIDANCE);
        }

        @Test
        @DisplayName("요청 집합의 순서와 무관하게 선언 순서로 반환한다")
        void orderIsIndependentOfRequestedSetOrder() {
            List<RouteResult> routes = routeService.route(공학관_101호, 공학관_501호,
                    Set.of(RoutingMode.STAIR_AVOIDANCE, RoutingMode.SHORTEST));

            assertThat(routes).extracting(RouteResult::mode)
                    .containsExactly(RoutingMode.SHORTEST, RoutingMode.STAIR_AVOIDANCE);
        }

        @Test
        @DisplayName("동일 경로를 내는 두 모드도 병합하지 않고 각각 남는다")
        void identicalRoutesAreNotMerged() {
            List<RouteResult> routes = routeService.route(공학관_101호, 공학관_501호, Set.of());

            RouteResult shortest = routes.getFirst();
            RouteResult indoor = routes.get(1);
            // 노드열이 완전히 같아도 별도 원소여야 한다 — 클라이언트가 모드 라벨을 붙여야 하므로.
            assertThat(indoor.polyline()).isEqualTo(shortest.polyline());
            assertThat(indoor.mode()).isNotEqualTo(shortest.mode());
            assertThat(routes).hasSize(3);
        }

        @Test
        @DisplayName("각 후보가 자신의 mode를 보유한다")
        void eachCandidateCarriesItsMode() {
            List<RouteResult> routes = routeService.route(공학관_101호, 학생회관_카페, Set.of());

            assertThat(routes).allSatisfy(route -> assertThat(route.mode()).isNotNull());
            assertThat(routes).extracting(RouteResult::mode).doesNotHaveDuplicates();
        }

        @Test
        @DisplayName("모드마다 summary가 달라질 수 있다")
        void summariesDifferByMode() {
            List<RouteResult> routes = routeService.route(공학관_101호, 학생회관_카페, Set.of());

            assertThat(routes).extracting(route -> route.summary().distanceMeters())
                    .containsExactly(177.0, 185.0, 177.0);
        }

        @Test
        @DisplayName("전 모드 실패 시 빈 목록 (교외 상점은 간선이 없다)")
        void allModesFailYieldsEmptyList() {
            assertThat(routeService.route(공학관_101호, 교외상점, Set.of())).isEmpty();
        }

        @Test
        @DisplayName("미존재 nodeId는 NODE_NOT_FOUND")
        void missingNodeThrows() {
            assertThatThrownBy(() -> routeService.route(999_999L, 공학관_501호, Set.of()))
                    .isInstanceOf(CustomException.class)
                    .extracting(exception -> ((CustomException) exception).getErrorCode())
                    .isEqualTo(ErrorCode.NODE_NOT_FOUND);
        }
    }

    @Nested
    @DisplayName("MultiEntranceTest — 다중 입구")
    class MultiEntrance {

        @Test
        @DisplayName("SYMBOLIC 출발지는 최단 입구를 골라 usedNodeId·entranceName에 담는다")
        void picksNearestEntrance() {
            RouteResult route = routeService
                    .route(공학관, 학생회관, Set.of(RoutingMode.SHORTEST)).getFirst();

            assertThat(route.from().nodeId()).isEqualTo(공학관);
            assertThat(route.from().usedNodeId()).isEqualTo(12L);
            assertThat(route.from().entranceName()).isEqualTo("후문");
        }

        @Test
        @DisplayName("ENTRANCE 자손이 2개 이상이면 multiEntrance = true")
        void multiEntranceFlag() {
            RouteResult route = routeService
                    .route(공학관, 학생회관, Set.of(RoutingMode.SHORTEST)).getFirst();

            assertThat(route.from().multiEntrance()).isTrue();   // 공학관: 정문·후문·3층 연결통로
            assertThat(route.to().multiEntrance()).isFalse();    // 학생회관: 정문 하나뿐
        }

        @Test
        @DisplayName("모드별로 usedNodeId·entranceName이 독립적으로 달라진다")
        void usedEntranceDiffersPerCandidate() {
            List<RouteResult> routes = routeService.route(공학관, 학생회관,
                    Set.of(RoutingMode.SHORTEST, RoutingMode.INDOOR_PREFERRED));

            // ROUTING.md §6: from/to의 entranceLabel·nodeId는 후보별로 독립이며 공유하지 않는다.
            assertThat(routes.getFirst().from().usedNodeId()).isEqualTo(12L);
            assertThat(routes.getFirst().from().entranceName()).isEqualTo("후문");
            assertThat(routes.get(1).from().usedNodeId()).isEqualTo(11L);
            assertThat(routes.get(1).from().entranceName()).isEqualTo("정문");
        }

        @Test
        @DisplayName("SYMBOLIC → SYMBOLIC은 양쪽 모두 입구로 치환된다")
        void bothEndpointsResolveToEntrances() {
            RouteResult route = routeService.route(공학관, 본관, Set.of(RoutingMode.SHORTEST)).getFirst();

            assertThat(route.from().usedNodeId()).isEqualTo(13L);
            assertThat(route.from().entranceName()).isEqualTo("3층 연결통로");
            assertThat(route.to().usedNodeId()).isEqualTo(23L);
            assertThat(route.to().entranceName()).isEqualTo("3층 연결통로");
        }

        @Test
        @DisplayName("SYMBOLIC이 아닌 노드는 usedNodeId == nodeId이고 entranceName은 null")
        void nonSymbolicEndpointUsesItself() {
            RouteResult route = routeService
                    .route(공학관_101호, 학생회관_카페, Set.of(RoutingMode.SHORTEST)).getFirst();

            assertThat(route.from().usedNodeId()).isEqualTo(공학관_101호);
            assertThat(route.from().entranceName()).isNull();
            assertThat(route.from().multiEntrance()).isFalse();
            assertThat(route.to().usedNodeId()).isEqualTo(학생회관_카페);
            assertThat(route.to().entranceName()).isNull();
        }
    }
}
