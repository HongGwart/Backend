package com.honggwart.map.api;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

import com.honggwart.map.global.config.ElasticsearchConfig;
import com.honggwart.map.domain.routing.application.GraphRegistry;
import com.honggwart.map.domain.search.application.NodeIndexer;
import com.honggwart.map.helper.IntegrationTest;

import tools.jackson.databind.ObjectMapper;

/**
 * 관리자 API 검증 (API.md "검증 &gt; AdminControllerTest · AdminFlowTest").
 *
 * <p>시드를 건드리므로 만든 것을 <b>명시적으로 되돌린다</b>. 롤백에 기대면 DB만 되돌아가고
 * ES 색인과 인메모리 그래프에는 잔재가 남아 다른 테스트를 오염시킨다.
 */
@AutoConfigureMockMvc
class AdminApiTest extends IntegrationTest {

    private static final long 공학관 = 1L;
    private static final long 학생회관_카페 = 201L;
    private static final long 실외노드_301 = 301L;

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private NodeIndexer nodeIndexer;

    @Autowired
    private ElasticsearchConfig elasticsearchConfig;

    @Autowired
    private GraphRegistry graphRegistry;

    /** 테스트가 만든 자원. 역순으로 지운다(간선 → 시설 → 노드). */
    private final List<Runnable> cleanups = new ArrayList<>();

    @BeforeEach
    void setUp() {
        elasticsearchConfig.createIndexIfAbsent();
        nodeIndexer.reindexAll();
    }

    @AfterEach
    void tearDown() {
        for (int i = cleanups.size() - 1; i >= 0; i--) {
            try {
                cleanups.get(i).run();
            } catch (Exception ignored) {
                // 이미 지워진 자원 — 정리 실패가 테스트 결과를 가리지 않게 한다.
            }
        }
        cleanups.clear();
        graphRegistry.reload();
        nodeIndexer.reindexAll();
    }

    private long createAndGetId(String path, Object body) throws Exception {
        String response = mockMvc.perform(post(path)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(body)))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        return objectMapper.readTree(response).get("id").asLong();
    }

    private void deleteLater(String path) {
        cleanups.add(() -> {
            try {
                mockMvc.perform(delete(path));
            } catch (Exception exception) {
                throw new IllegalStateException(exception);
            }
        });
    }

    @Nested
    @DisplayName("AdminControllerTest — CRUD 계약")
    class Crud {

        @Test
        @DisplayName("노드 생성 → 201과 Location 헤더")
        void createNodeReturnsCreatedWithLocation() throws Exception {
            String body = objectMapper.writeValueAsString(java.util.Map.of(
                    "name", "관리자테스트노드", "lat", 37.5512, "lng", 126.9251,
                    "floor", 1, "nodeType", "POI", "searchable", true));

            String location = mockMvc.perform(post("/api/admin/nodes")
                            .contentType(MediaType.APPLICATION_JSON).content(body))
                    .andExpect(status().isCreated())
                    .andExpect(header().exists("Location"))
                    .andExpect(jsonPath("$.id").exists())
                    .andReturn().getResponse().getHeader("Location");

            deleteLater("/api/admin/nodes/" + location.substring(location.lastIndexOf('/') + 1));
            // Location이 가리키는 곳이 실제로 조회 가능해야 한다.
            mockMvc.perform(get(location)).andExpect(status().isOk());
        }

        @Test
        @DisplayName("parent_node_id를 지정한 ENTRANCE 자식이 부모의 entrances에 반영된다")
        void entranceChildAppearsInParentDetail() throws Exception {
            long entranceId = createAndGetId("/api/admin/nodes", java.util.Map.of(
                    "name", "임시출입구", "lat", 37.5510, "lng", 126.9252, "floor", 1,
                    "parentNodeId", 공학관, "nodeType", "ENTRANCE", "searchable", false,
                    "properties", java.util.Map.of("isPrimary", false)));
            deleteLater("/api/admin/nodes/" + entranceId);

            // 출입구 등록에 별도 엔드포인트는 없다 — 일반 노드 생성이 곧 출입구다(API.md §3).
            mockMvc.perform(get("/api/nodes/{id}", 공학관))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.entrances.length()").value(4))
                    .andExpect(jsonPath("$.entrances[?(@.nodeId == %d)].name".formatted(entranceId))
                            .value("임시출입구"));
        }

        @Test
        @DisplayName("노드 수정 후 상세에 반영된다")
        void updateNodeIsReflected() throws Exception {
            long nodeId = createAndGetId("/api/admin/nodes", java.util.Map.of(
                    "name", "수정전", "lat", 37.5512, "lng", 126.9251,
                    "floor", 1, "nodeType", "POI", "searchable", true));
            deleteLater("/api/admin/nodes/" + nodeId);

            mockMvc.perform(put("/api/admin/nodes/{id}", nodeId)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(java.util.Map.of(
                                    "name", "수정후", "lat", 37.5513, "lng", 126.9252,
                                    "floor", 2, "nodeType", "POI", "searchable", true))))
                    .andExpect(status().isOk());

            mockMvc.perform(get("/api/nodes/{id}", nodeId))
                    .andExpect(jsonPath("$.displayName").value("수정후"))
                    .andExpect(jsonPath("$.floor").value("2"))
                    .andExpect(jsonPath("$.floorOrder").value(2));
        }

        @Test
        @DisplayName("Facility CRUD가 동작한다")
        void facilityCrud() throws Exception {
            long nodeId = createAndGetId("/api/admin/nodes", java.util.Map.of(
                    "name", "임시매점", "lat", 37.5512, "lng", 126.9251,
                    "floor", 1, "nodeType", "POI", "searchable", true));
            deleteLater("/api/admin/nodes/" + nodeId);

            long facilityId = createAndGetId("/api/admin/facilities", java.util.Map.of(
                    "nodeId", nodeId, "category", "CONVENIENCE_STORE", "onCampus", true));

            mockMvc.perform(get("/api/nodes/{id}", nodeId))
                    .andExpect(jsonPath("$.facility.category").value("CONVENIENCE_STORE"))
                    .andExpect(jsonPath("$.facility.onCampus").value(true));

            mockMvc.perform(put("/api/admin/facilities/{id}", facilityId)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(java.util.Map.of(
                                    "nodeId", nodeId, "category", "CAFE", "onCampus", false))))
                    .andExpect(status().isOk());
            mockMvc.perform(get("/api/nodes/{id}", nodeId))
                    .andExpect(jsonPath("$.facility.category").value("CAFE"))
                    .andExpect(jsonPath("$.facility.onCampus").value(false));

            mockMvc.perform(delete("/api/admin/facilities/{id}", facilityId))
                    .andExpect(status().isNoContent());
            mockMvc.perform(get("/api/nodes/{id}", nodeId))
                    .andExpect(jsonPath("$.facility").doesNotExist());
        }

        @Test
        @DisplayName("별칭 추가·삭제가 동작한다")
        void aliasCrud() throws Exception {
            long nodeId = createAndGetId("/api/admin/nodes", java.util.Map.of(
                    "name", "별칭테스트노드", "lat", 37.5512, "lng", 126.9251,
                    "floor", 1, "nodeType", "POI", "searchable", true));
            deleteLater("/api/admin/nodes/" + nodeId);

            long aliasId = createAndGetId("/api/admin/nodes/" + nodeId + "/aliases",
                    java.util.Map.of("alias", "감마델타"));

            mockMvc.perform(get("/api/search/autocomplete").param("q", "감마델타"))
                    .andExpect(jsonPath("$.suggestions[0].nodeId").value(nodeId));

            mockMvc.perform(delete("/api/admin/nodes/{id}/aliases/{aliasId}", nodeId, aliasId))
                    .andExpect(status().isNoContent());
            mockMvc.perform(get("/api/search/autocomplete").param("q", "감마델타"))
                    .andExpect(jsonPath("$.suggestions").isEmpty());
        }

        @Test
        @DisplayName("필수 필드 누락 → 400 + 공통 오류 형식")
        void missingRequiredFieldIsBadRequest() throws Exception {
            mockMvc.perform(post("/api/admin/nodes")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"name\":\"불완전\"}"))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.error.code").value("INVALID_PARAMETER"))
                    .andExpect(jsonPath("$.error.message").exists());
        }

        @Test
        @DisplayName("존재하지 않는 부모를 참조하면 404")
        void unknownParentIsNotFound() throws Exception {
            mockMvc.perform(post("/api/admin/nodes")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(java.util.Map.of(
                                    "name", "고아", "lat", 37.55, "lng", 126.92,
                                    "parentNodeId", 999_999, "nodeType", "POI"))))
                    .andExpect(status().isNotFound())
                    .andExpect(jsonPath("$.error.code").value("NODE_NOT_FOUND"));
        }
    }

    @Nested
    @DisplayName("AdminFlowTest — 변경이 검색·라우팅에 반영되는지")
    class Flow {

        @Test
        @DisplayName("노드 생성 → /api/nodes/{id}로 즉시 조회 가능")
        void createdNodeIsImmediatelyReadable() throws Exception {
            long nodeId = createAndGetId("/api/admin/nodes", java.util.Map.of(
                    "name", "즉시조회노드", "lat", 37.5512, "lng", 126.9251,
                    "floor", 1, "nodeType", "POI", "searchable", true));
            deleteLater("/api/admin/nodes/" + nodeId);

            mockMvc.perform(get("/api/nodes/{id}", nodeId))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.displayName").value("즉시조회노드"));
        }

        @Test
        @DisplayName("노드·간선 생성 후 그 노드를 경유하는 경로가 라우팅 결과에 등장한다")
        void newNodeBecomesRoutable() throws Exception {
            long nodeId = createAndGetId("/api/admin/nodes", java.util.Map.of(
                    "name", "신규경유지", "lat", 37.55112, "lng", 126.92498,
                    "floor", 0, "nodeType", "POI", "searchable", true));
            deleteLater("/api/admin/nodes/" + nodeId);

            // 경로가 성립하려면 그래프에 연결돼야 한다.
            mockMvc.perform(get("/api/route")
                            .param("fromNodeId", String.valueOf(nodeId))
                            .param("toNodeId", String.valueOf(학생회관_카페)))
                    .andExpect(status().isNotFound());

            long edgeId = createAndGetId("/api/admin/edges", java.util.Map.of(
                    "fromNodeId", nodeId, "toNodeId", 실외노드_301,
                    "weight", 12.0, "edgeType", "OUTDOOR_PATH", "isIndoor", false));
            cleanups.add(() -> {
                try {
                    mockMvc.perform(delete("/api/admin/edges/{id}", edgeId));
                } catch (Exception exception) {
                    throw new IllegalStateException(exception);
                }
            });

            // GraphChangedEvent가 커밋 후 자동 reload하므로 수동 reload 없이 경로가 생겨야 한다.
            mockMvc.perform(get("/api/route")
                            .param("fromNodeId", String.valueOf(nodeId))
                            .param("toNodeId", String.valueOf(학생회관_카페)))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.routes[0].polyline[0].lat").value(37.55112));
        }

        @Test
        @DisplayName("POST /api/admin/graph/reload가 그래프를 다시 만든다")
        void manualGraphReload() throws Exception {
            mockMvc.perform(post("/api/admin/graph/reload"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.nodes").value(37))
                    .andExpect(jsonPath("$.edges").value(45));
        }

        @Test
        @DisplayName("POST /api/admin/index/reindex 후 자동완성이 정상 동작한다")
        void reindexKeepsAutocompleteWorking() throws Exception {
            mockMvc.perform(post("/api/admin/index/reindex"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.indexed").value(12));

            mockMvc.perform(get("/api/search/autocomplete").param("q", "공학"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.suggestions.length()").value(4));
        }

        @Test
        @DisplayName("노드를 지우면 검색·라우팅에서 함께 사라진다")
        void deletionPropagatesToSearchAndRouting() throws Exception {
            long nodeId = createAndGetId("/api/admin/nodes", java.util.Map.of(
                    "name", "삭제전파노드", "lat", 37.5512, "lng", 126.9251,
                    "floor", 1, "nodeType", "POI", "searchable", true));

            mockMvc.perform(get("/api/search/autocomplete").param("q", "삭제전파노드"))
                    .andExpect(jsonPath("$.suggestions[0].nodeId").value(nodeId));

            mockMvc.perform(delete("/api/admin/nodes/{id}", nodeId))
                    .andExpect(status().isNoContent());

            mockMvc.perform(get("/api/search/autocomplete").param("q", "삭제전파노드"))
                    .andExpect(jsonPath("$.suggestions").isEmpty());
            mockMvc.perform(get("/api/nodes/{id}", nodeId))
                    .andExpect(status().isNotFound());
        }
    }
}
