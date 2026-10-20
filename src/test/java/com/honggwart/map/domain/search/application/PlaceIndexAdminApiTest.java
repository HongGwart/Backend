package com.honggwart.map.domain.search.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.honggwart.map.domain.search.domain.PlaceDocument;
import com.honggwart.map.helper.IntegrationTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.data.elasticsearch.core.ElasticsearchOperations;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;

@AutoConfigureMockMvc
@TestPropertySource(properties = {"honggwart.admin.api-key=place-index-test-key", "app.places.enabled=false"})
class PlaceIndexAdminApiTest extends IntegrationTest {
    @Autowired MockMvc mvc;
    @Autowired ElasticsearchOperations operations;

    @Test
    void placeIndexCanBePreparedBeforeEnablingPublicPlaceSearch() throws Exception {
        mvc.perform(post("/api/admin/index/places/reindex")).andExpect(status().isUnauthorized());
        mvc.perform(post("/api/admin/index/places/reindex")
                        .header("X-Honggwart-Admin-Key", "place-index-test-key"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.indexed").value(0));
        assertThat(operations.indexOps(PlaceDocument.class).exists()).isTrue();
        mvc.perform(get("/api/search/autocomplete").param("q", "T501"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.suggestions[0].nodeId").value(101))
                .andExpect(jsonPath("$.suggestions[0].placeId").isEmpty());
    }
}
