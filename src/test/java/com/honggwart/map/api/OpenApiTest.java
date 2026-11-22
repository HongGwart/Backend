package com.honggwart.map.api;

import java.util.Map;
import com.jayway.jsonpath.DocumentContext;
import com.jayway.jsonpath.JsonPath;
import com.honggwart.map.helper.IntegrationTest;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.TestPropertySource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@AutoConfigureMockMvc
@TestPropertySource(properties = "honggwart.admin.api-key=swagger-test-key")
class OpenApiTest extends IntegrationTest {
    @Autowired MockMvc mvc;
    @Autowired @Qualifier("requestMappingHandlerMapping") RequestMappingHandlerMapping mappings;

    @Test
    void everyApiHandlerIsDocumentedWithSummaryAndCorrectSecurity() throws Exception {
        String json = mvc.perform(get("/v3/api-docs")).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        DocumentContext spec = JsonPath.parse(json);
        Map<String, Map<String, Map<String, Object>>> paths = spec.read("$.paths");
        assertThat(paths).isNotEmpty();
        mappings.getHandlerMethods().forEach((mapping, handler) -> {
            for (String path : mapping.getPatternValues()) {
                if (!path.startsWith("/api/")) continue;
                assertThat(paths).containsKey(path);
                mapping.getMethodsCondition().getMethods().forEach(method -> {
                    Map<String, Object> operation = paths.get(path).get(method.name().toLowerCase());
                    assertThat(operation).isNotNull();
                    assertThat((String) operation.get("summary")).isNotBlank();
                    if (path.startsWith("/api/admin/")) {
                        assertThat(operation.get("security").toString()).contains("adminApiKey");
                    } else {
                        assertThat(operation).doesNotContainKey("security");
                    }
                });
            }
        });
        assertThat((String) spec.read("$.components.securitySchemes.adminApiKey.name"))
                .isEqualTo("X-Honggwart-Admin-Key");
        assertThat((String) spec.read("$.components.securitySchemes.adminApiKey.type")).isEqualTo("apiKey");
        assertThat((String) spec.read("$.components.securitySchemes.adminApiKey.in")).isEqualTo("header");
        assertThat(paths).doesNotContainKey("/error");
    }

    @Test
    void responseSchemasAndMultipartUploadMatchApiContracts() throws Exception {
        mvc.perform(get("/v3/api-docs"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.paths['/api/admin/nodes'].post.responses['201'].content['application/json'].schema['$ref']").value("#/components/schemas/IdResponse"))
                .andExpect(jsonPath("$.paths['/api/admin/nodes/{id}'].delete.responses['204'].content").doesNotExist())
                .andExpect(jsonPath("$.paths['/api/admin/nodes'].post.responses['401'].content['application/json'].schema['$ref']").value("#/components/schemas/ErrorResponse"))
                .andExpect(jsonPath("$.paths['/api/admin/layers/{id}/images'].post.requestBody.content['multipart/form-data']").exists())
                .andExpect(jsonPath("$.paths['/api/admin/layers/{layerId}/images/{imageId}/content'].get.responses['200'].content['image/*'].schema.format").value("binary"));
    }

    @Test
    void routeIndicatorSchemasDistinguishCandidateSummaryFromSamePlace() throws Exception {
        mvc.perform(get("/v3/api-docs"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.components.schemas.SummaryDto.properties.indoorPercent.type").value("integer"))
                .andExpect(jsonPath("$.components.schemas.SummaryDto.properties.indoorPercent.minimum").value(0))
                .andExpect(jsonPath("$.components.schemas.SummaryDto.properties.indoorPercent.maximum").value(100))
                .andExpect(jsonPath("$.components.schemas.SummaryDto.properties.elevatorCongested.type").value("boolean"))
                .andExpect(jsonPath("$.components.schemas.FloorChangeMetaDto.properties.congested.type").value("boolean"))
                .andExpect(jsonPath("$.components.schemas.SamePlaceSummary.properties.indoorPercent").doesNotExist())
                .andExpect(jsonPath("$.components.schemas.SamePlaceSummary.properties.elevatorCongested").doesNotExist());
    }

    @Test
    void photoContractsDescribeOrderedArraysExpiryAndBoundedBatchInput() throws Exception {
        mvc.perform(get("/v3/api-docs"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.paths['/api/places/{placeId}/photos'].get.responses['200'].content['application/json'].schema['$ref']")
                        .value("#/components/schemas/PlacePhotosResponse"))
                .andExpect(jsonPath("$.paths['/api/places/{placeId}/photos'].get.responses['404'].content['application/json'].schema['$ref']")
                        .value("#/components/schemas/ErrorResponse"))
                .andExpect(jsonPath("$.paths['/api/place-photos'].get.responses['200'].content['application/json'].schema['$ref']")
                        .value("#/components/schemas/PlacePhotoBatchResponse"))
                .andExpect(jsonPath("$.paths['/api/place-photos'].get.parameters[0].schema.maxItems").value(100))
                .andExpect(jsonPath("$.components.schemas.PlacePhotosResponse.required",
                        org.hamcrest.Matchers.containsInAnyOrder("placeId", "photos")))
                .andExpect(jsonPath("$.components.schemas.PlacePhotosResponse.properties.photos.type").value("array"))
                .andExpect(jsonPath("$.components.schemas.PhotoResponse.required",
                        org.hamcrest.Matchers.containsInAnyOrder("url", "expiresAt")))
                .andExpect(jsonPath("$.components.schemas.PhotoResponse.properties.expiresAt.type").value("string"))
                .andExpect(jsonPath("$.components.schemas.PhotoResponse.properties.expiresAt.format").value("date-time"))
                .andExpect(jsonPath("$.components.schemas.PhotoResponse.properties.objectKey").doesNotExist())
                .andExpect(jsonPath("$.paths['/api/photos/download-url']").doesNotExist());
    }

    @Test
    void swaggerUiIsAvailableWithoutAnAdminKey() throws Exception {
        mvc.perform(get("/swagger-ui.html")).andExpect(status().is3xxRedirection());
        mvc.perform(get("/swagger-ui/index.html")).andExpect(status().isOk())
                .andExpect(content().string(org.hamcrest.Matchers.containsString("Swagger UI")));
        mvc.perform(get("/api/admin/layers")).andExpect(status().isUnauthorized());
    }
}
