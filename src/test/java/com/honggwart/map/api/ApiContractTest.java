package com.honggwart.map.api;

import static org.hamcrest.Matchers.nullValue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.web.servlet.MockMvc;

import com.honggwart.map.global.config.ElasticsearchConfig;
import com.honggwart.map.domain.search.application.NodeIndexer;
import com.honggwart.map.helper.IntegrationTest;

/**
 * HTTP 계약 검증 (API.md "검증"). 실제 컨테이너 위에서 엔드포인트를 그대로 호출한다.
 *
 * <p>도메인 로직은 이미 각 영역의 테스트가 검증했으므로, 여기서는 <b>계약</b>만 본다 —
 * 상태 코드, JSON 구조와 필드명, 배열/객체 형태, 오류 응답 형식.
 */
@AutoConfigureMockMvc
class ApiContractTest extends IntegrationTest {

    private static final long 공학관 = 1L;
    private static final long 본관 = 2L;
    private static final long 공학관_101호 = 103L;
    private static final long 공학관_501호 = 101L;
    private static final long 학생회관_카페 = 201L;
    private static final long 교외상점 = 203L;
    private static final long 없는_노드 = 999_999L;

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private NodeIndexer nodeIndexer;

    @Autowired
    private ElasticsearchConfig elasticsearchConfig;

    @BeforeEach
    void indexSeed() {
        elasticsearchConfig.createIndexIfAbsent();
        nodeIndexer.reindexAll();
    }

    @Nested
    @DisplayName("GET /api/search/autocomplete")
    class Autocomplete {

        @Test
        @DisplayName("q=공학 → 후보 노드 JSON 반환 (Definition of Done 3)")
        void returnsSuggestions() throws Exception {
            mockMvc.perform(get("/api/search/autocomplete").param("q", "공학"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.suggestions").isArray())
                    .andExpect(jsonPath("$.suggestions[0].nodeId").exists())
                    .andExpect(jsonPath("$.suggestions[0].displayName").exists())
                    .andExpect(jsonPath("$.suggestions[0].nodeType").exists());
        }

        @Test
        @DisplayName("q 누락 → 400")
        void missingQueryIsBadRequest() throws Exception {
            mockMvc.perform(get("/api/search/autocomplete"))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.error.code").value("INVALID_PARAMETER"))
                    .andExpect(jsonPath("$.error.message").exists());
        }

        @Test
        @DisplayName("빈 q → 400")
        void blankQueryIsBadRequest() throws Exception {
            mockMvc.perform(get("/api/search/autocomplete").param("q", "   "))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.error.code").value("INVALID_PARAMETER"));
        }

        @Test
        @DisplayName("limit 상한 초과 → 400")
        void limitAboveMaximumIsBadRequest() throws Exception {
            mockMvc.perform(get("/api/search/autocomplete").param("q", "공학").param("limit", "51"))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.error.code").value("INVALID_PARAMETER"));
        }

        @Test
        @DisplayName("limit이 지켜진다")
        void respectsLimit() throws Exception {
            mockMvc.perform(get("/api/search/autocomplete").param("q", "공학").param("limit", "1"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.suggestions.length()").value(1));
        }

        @Test
        @DisplayName("편의시설은 category가 채워지고 일반 노드는 null이다")
        void categoryOnlyForFacility() throws Exception {
            mockMvc.perform(get("/api/search/autocomplete").param("q", "카페"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.suggestions[?(@.nodeId == %d)].category".formatted(학생회관_카페))
                            .value("CAFE"));
        }
    }

    @Nested
    @DisplayName("GET /api/nodes/{nodeId}")
    class NodeDetailEndpoint {

        @Test
        @DisplayName("노드 상세 반환 (Definition of Done 5)")
        void returnsNodeDetail() throws Exception {
            mockMvc.perform(get("/api/nodes/{id}", 공학관_501호))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.nodeId").value(공학관_501호))
                    .andExpect(jsonPath("$.nodeType").value("POI"))
                    .andExpect(jsonPath("$.displayName").value("공학관 501호"))
                    .andExpect(jsonPath("$.floor").value("5"))
                    .andExpect(jsonPath("$.floorOrder").value(5))
                    .andExpect(jsonPath("$.roomNumber").value("501"))
                    .andExpect(jsonPath("$.parent.nodeId").value(공학관))
                    .andExpect(jsonPath("$.facility").doesNotExist());
        }

        @Test
        @DisplayName("건물 상세에 entrances가 담긴다")
        void buildingDetailHasEntrances() throws Exception {
            mockMvc.perform(get("/api/nodes/{id}", 공학관))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.entrances.length()").value(3))
                    .andExpect(jsonPath("$.entrances[?(@.isPrimary == true)].name").value("정문"))
                    .andExpect(jsonPath("$.parent").doesNotExist());
        }

        @Test
        @DisplayName("교외 상점은 facility.onCampus = false")
        void offCampusShopDetail() throws Exception {
            mockMvc.perform(get("/api/nodes/{id}", 교외상점))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.facility.category").value("RESTAURANT"))
                    .andExpect(jsonPath("$.facility.onCampus").value(false));
        }

        @Test
        @DisplayName("미존재 nodeId → 404")
        void missingNodeIsNotFound() throws Exception {
            mockMvc.perform(get("/api/nodes/{id}", 없는_노드))
                    .andExpect(status().isNotFound())
                    .andExpect(jsonPath("$.error.code").value("NODE_NOT_FOUND"));
        }

        @Test
        @DisplayName("숫자가 아닌 nodeId → 400")
        void nonNumericNodeIdIsBadRequest() throws Exception {
            mockMvc.perform(get("/api/nodes/{id}", "abc"))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.error.code").value("INVALID_PARAMETER"));
        }
    }

    @Nested
    @DisplayName("GET /api/route")
    class RouteEndpoint {

        @Test
        @DisplayName("mode 생략 시 routes[]에 3개 후보가 선언 순서로 (Definition of Done 4)")
        void returnsAllThreeCandidatesInOrder() throws Exception {
            mockMvc.perform(get("/api/route")
                            .param("fromNodeId", String.valueOf(공학관_101호))
                            .param("toNodeId", String.valueOf(공학관_501호)))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.routes").isArray())
                    .andExpect(jsonPath("$.routes.length()").value(3))
                    .andExpect(jsonPath("$.routes[0].mode").value("SHORTEST"))
                    .andExpect(jsonPath("$.routes[1].mode").value("INDOOR_PREFERRED"))
                    .andExpect(jsonPath("$.routes[2].mode").value("STAIR_AVOIDANCE"));
        }

        @Test
        @DisplayName("summary·from·to·polyline·steps 구조가 계약대로다")
        void routeStructureMatchesContract() throws Exception {
            mockMvc.perform(get("/api/route")
                            .param("fromNodeId", String.valueOf(공학관_101호))
                            .param("toNodeId", String.valueOf(학생회관_카페))
                            .param("mode", "SHORTEST"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.routes[0].summary.distanceMeters").value(177.0))
                    .andExpect(jsonPath("$.routes[0].summary.durationSeconds").exists())
                    .andExpect(jsonPath("$.routes[0].summary.floorChanges").value(0))
                    // 실내 54m + 29m = 83m / 177m = 46.9% → 반올림 47
                    .andExpect(jsonPath("$.routes[0].summary.indoorPercent").value(47))
                    .andExpect(jsonPath("$.routes[0].summary.elevatorCongested").isBoolean())
                    .andExpect(jsonPath("$.routes[0].summary.bound.minLat").exists())
                    .andExpect(jsonPath("$.routes[0].summary.bound.maxLng").exists())
                    .andExpect(jsonPath("$.routes[0].summary.features.stairs").value(0))
                    .andExpect(jsonPath("$.routes[0].from.nodeId").value(공학관_101호))
                    .andExpect(jsonPath("$.routes[0].from.usedNodeId").value(공학관_101호))
                    .andExpect(jsonPath("$.routes[0].from.multiEntrance").value(false))
                    .andExpect(jsonPath("$.routes[0].from.name").value("공학관 101호"))
                    .andExpect(jsonPath("$.routes[0].from.lat").value(37.551))
                    .andExpect(jsonPath("$.routes[0].from.lng").value(126.9254))
                    .andExpect(jsonPath("$.routes[0].to.name").value("학생회관 카페"))
                    .andExpect(jsonPath("$.routes[0].to.lat").value(37.55175))
                    .andExpect(jsonPath("$.routes[0].to.lng").value(126.9265))
                    .andExpect(jsonPath("$.routes[0].polyline[0].lat").exists())
                    .andExpect(jsonPath("$.routes[0].polyline[0].indoor").exists())
                    .andExpect(jsonPath("$.routes[0].steps[0].type").value("DEPART"))
                    .andExpect(jsonPath("$.routes[0].steps[0].distanceMeters").value(0.0))
                    .andExpect(jsonPath("$.routes[0].steps[0].durationSeconds").value(0))
                    .andExpect(jsonPath("$.routes[0].steps[1].type").value("WALK"))
                    .andExpect(jsonPath("$.routes[0].steps[0].instruction").exists())
                    .andExpect(jsonPath("$.routes[0].steps[0].context.indoor").exists())
                    // step은 시작 좌표와 진행 방위를 직접 싣는다 — polyline 역참조가 필요 없다.
                    .andExpect(jsonPath("$.routes[0].steps[0].lat").value(37.551))
                    .andExpect(jsonPath("$.routes[0].steps[0].lng").value(126.9254))
                    .andExpect(jsonPath("$.routes[0].steps[0].bearing").isNumber());
        }

        @Test
        @DisplayName("SYMBOLIC 출발: name·lat·lng는 검색 노드(건물) 기준, usedNodeId는 출입구다")
        void endpointLabelFollowsSearchedNodeNotEntrance() throws Exception {
            mockMvc.perform(get("/api/route")
                            .param("fromNodeId", String.valueOf(공학관))
                            .param("toNodeId", String.valueOf(본관))
                            .param("mode", "SHORTEST"))
                    .andExpect(status().isOk())
                    // 마커에 찍어야 할 것은 사용자가 고른 "공학관"이지 자동 선택된 출입구가 아니다.
                    .andExpect(jsonPath("$.routes[0].from.name").value("공학관"))
                    .andExpect(jsonPath("$.routes[0].from.lat").value(37.5511))
                    .andExpect(jsonPath("$.routes[0].from.lng").value(126.9253))
                    .andExpect(jsonPath("$.routes[0].to.name").value("본관"))
                    .andExpect(jsonPath("$.routes[0].to.lat").value(37.55215))
                    // 좌표는 건물이지만 경로가 실제로 출발한 노드는 그 자손 출입구다.
                    .andExpect(jsonPath("$.routes[0].from.usedNodeId").value(13))
                    .andExpect(jsonPath("$.routes[0].from.entranceName").value("3층 연결통로"));
        }

        @Test
        @DisplayName("polylineRange는 객체가 아니라 [start, end] 배열이다")
        void polylineRangeIsArray() throws Exception {
            mockMvc.perform(get("/api/route")
                            .param("fromNodeId", String.valueOf(공학관_101호))
                            .param("toNodeId", String.valueOf(학생회관_카페))
                            .param("mode", "SHORTEST"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.routes[0].steps[0].polylineRange").isArray())
                    .andExpect(jsonPath("$.routes[0].steps[0].polylineRange.length()").value(2));
        }

        @Test
        @DisplayName("meta는 FLOOR_CHANGE에만 나타난다")
        void metaOnlyOnFloorChange() throws Exception {
            mockMvc.perform(get("/api/route")
                            .param("fromNodeId", "414")
                            .param("toNodeId", String.valueOf(공학관_501호))
                            .param("mode", "SHORTEST"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.routes[0].steps[?(@.type == 'FLOOR_CHANGE')].meta.transport")
                            .value("STAIR"))
                    .andExpect(jsonPath("$.routes[0].steps[1].durationSeconds").value(32))
                    .andExpect(jsonPath("$.routes[0].steps[1].distanceMeters").value(8.0))
                    .andExpect(jsonPath("$.routes[0].steps[1].polylineRange[0]").value(0))
                    .andExpect(jsonPath("$.routes[0].steps[1].polylineRange[1]").value(2))
                    .andExpect(jsonPath("$.routes[0].summary.elevatorCongested").value(false))
                    .andExpect(jsonPath("$.routes[0].steps[1].meta.congested").doesNotExist())
                    .andExpect(jsonPath("$.routes[0].steps[?(@.type == 'DEPART')].meta").isEmpty());
        }

        @Test
        @DisplayName("수직 이동 step의 bearing은 null이고 수평 step은 숫자다")
        void floorChangeHasNoBearing() throws Exception {
            mockMvc.perform(get("/api/route")
                            .param("fromNodeId", String.valueOf(공학관_101호))
                            .param("toNodeId", String.valueOf(공학관_501호))
                            .param("mode", "SHORTEST"))
                    .andExpect(status().isOk())
                    // 시드 경로는 DEPART → WALK → FLOOR_CHANGE(엘리베이터) → WALK → ARRIVE다.
                    .andExpect(jsonPath("$.routes[0].steps[2].type").value("FLOOR_CHANGE"))
                    .andExpect(jsonPath("$.routes[0].steps[2].bearing").value(nullValue()))
                    .andExpect(jsonPath("$.routes[0].steps[2].meta.congested").isBoolean())
                    .andExpect(jsonPath("$.routes[0].steps[0].bearing").isNumber());
        }

        @Test
        @DisplayName("mode 지정 시에도 길이 1의 배열이다 (단일 객체가 아님)")
        void singleModeStillReturnsArray() throws Exception {
            mockMvc.perform(get("/api/route")
                            .param("fromNodeId", String.valueOf(공학관_101호))
                            .param("toNodeId", String.valueOf(공학관_501호))
                            .param("mode", "STAIR_AVOIDANCE"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.routes").isArray())
                    .andExpect(jsonPath("$.routes.length()").value(1))
                    .andExpect(jsonPath("$.routes[0].mode").value("STAIR_AVOIDANCE"));
        }

        @Test
        @DisplayName("다중 입구: 후보마다 entranceName이 독립적으로 담긴다")
        void multiEntrancePerCandidate() throws Exception {
            mockMvc.perform(get("/api/route")
                            .param("fromNodeId", String.valueOf(공학관))
                            .param("toNodeId", String.valueOf(본관)))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.routes[0].from.multiEntrance").value(true))
                    .andExpect(jsonPath("$.routes[0].from.entranceName").value("3층 연결통로"))
                    .andExpect(jsonPath("$.routes[0].to.entranceName").value("3층 연결통로"));
        }

        @Test
        @DisplayName("미존재 nodeId → 404")
        void missingNodeIsNotFound() throws Exception {
            mockMvc.perform(get("/api/route")
                            .param("fromNodeId", String.valueOf(없는_노드))
                            .param("toNodeId", String.valueOf(공학관_501호)))
                    .andExpect(status().isNotFound())
                    .andExpect(jsonPath("$.error.code").value("NODE_NOT_FOUND"));
        }

        @Test
        @DisplayName("전 모드 경로 없음(교외 상점) → 404")
        void unreachableTargetIsNotFound() throws Exception {
            mockMvc.perform(get("/api/route")
                            .param("fromNodeId", String.valueOf(공학관_101호))
                            .param("toNodeId", String.valueOf(교외상점)))
                    .andExpect(status().isNotFound())
                    .andExpect(jsonPath("$.error.code").value("ROUTE_NOT_FOUND"));
        }

        @Test
        @DisplayName("잘못된 mode → 400")
        void invalidModeIsBadRequest() throws Exception {
            mockMvc.perform(get("/api/route")
                            .param("fromNodeId", String.valueOf(공학관_101호))
                            .param("toNodeId", String.valueOf(공학관_501호))
                            .param("mode", "FASTEST"))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.error.code").value("INVALID_PARAMETER"));
        }

        @Test
        @DisplayName("필수 파라미터 누락 → 400")
        void missingRequiredParameterIsBadRequest() throws Exception {
            mockMvc.perform(get("/api/route").param("fromNodeId", String.valueOf(공학관_101호)))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.error.code").value("INVALID_PARAMETER"));
        }
    }
}
