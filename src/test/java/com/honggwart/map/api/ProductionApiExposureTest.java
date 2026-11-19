package com.honggwart.map.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.options;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.honggwart.map.domain.facility.api.AdminFacilityController;
import com.honggwart.map.domain.facility.application.AdminFacilityService;
import com.honggwart.map.domain.layer.api.FloorPlanCornerController;
import com.honggwart.map.domain.layer.application.FloorPlanCornerService;
import com.honggwart.map.domain.layer.dto.FloorPlanCornerDtos.Response;
import com.honggwart.map.domain.photo.api.PlacePhotoController;
import com.honggwart.map.domain.photo.application.PlacePhotoService;
import com.honggwart.map.domain.photo.dto.PlacePhotoDtos.PlacePhotosResponse;
import com.honggwart.map.global.config.AdminApiSecurityFilter;
import com.honggwart.map.global.config.OpenApiConfig;
import com.honggwart.map.global.config.ProductionApiExposureFilter;
import com.honggwart.map.global.config.WebConfig;
import com.honggwart.map.global.exception.GlobalExceptionHandler;
import java.util.List;
import java.util.Properties;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.core.env.Environment;
import org.springframework.core.io.ClassPathResource;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

/** Loads the real prod configuration and web auto-configuration without any DB or ES connection. */
@SpringBootTest(classes = ProductionApiExposureTest.WebApplication.class,
        properties = "honggwart.admin.api-key=production-disabled-test-key")
@ActiveProfiles("prod")
@AutoConfigureMockMvc
class ProductionApiExposureTest {
    private static final String KEY_HEADER = "X-Honggwart-Admin-Key";
    private static final String KEY = "production-disabled-test-key";

    @Autowired MockMvc mvc;
    @Autowired ApplicationContext context;
    @Autowired Environment environment;
    @Autowired @Qualifier("requestMappingHandlerMapping") RequestMappingHandlerMapping mappings;
    @MockitoBean AdminFacilityService facilities;
    @MockitoBean FloorPlanCornerService corners;
    @MockitoBean PlacePhotoService photos;

    @Test
    void productionConfigurationDisablesAdminAuthenticationAndDocumentationInfrastructure() {
        assertThat(context.getBeansOfType(ProductionApiExposureFilter.class)).hasSize(1);
        assertThat(context.getBeansOfType(AdminApiSecurityFilter.class)).isEmpty();
        assertThat(environment.getProperty("springdoc.api-docs.enabled", Boolean.class)).isFalse();
        assertThat(environment.getProperty("springdoc.swagger-ui.enabled", Boolean.class)).isFalse();
        assertThat(environment.getProperty("spring.web.resources.add-mappings", Boolean.class)).isFalse();
        assertThat(mappings.getHandlerMethods().keySet().stream()
                .flatMap(mapping -> mapping.getPatternValues().stream()))
                .noneMatch(path -> path.startsWith("/v3/api-docs") || path.startsWith("/swagger-ui"));
    }

    @Test
    void adminNamespaceIsHiddenForEveryHttpMethodEvenWithTheConfiguredKey() throws Exception {
        for (String path : List.of("/api/admin", "/api/admin/", "/api/admin/facilities/1",
                "/api/admin/future-resource")) {
            for (HttpMethod method : HttpMethod.values()) {
                mvc.perform(request(method, path)).andExpect(status().isNotFound());
                mvc.perform(request(method, path).header(KEY_HEADER, KEY))
                        .andExpect(status().isNotFound());
            }
        }
        mvc.perform(get("/backend/api/admin/facilities/1").contextPath("/backend")
                        .header(KEY_HEADER, KEY))
                .andExpect(status().isNotFound());
        verifyNoInteractions(facilities, corners);
    }

    @Test
    void adminPreflightIsHiddenBeforeCorsCanAdvertiseTheEndpoint() throws Exception {
        mvc.perform(options("/api/admin/facilities/1")
                        .header("Origin", "https://geojson.io")
                        .header("Access-Control-Request-Method", "DELETE")
                        .header("Access-Control-Request-Headers", KEY_HEADER))
                .andExpect(status().isNotFound())
                .andExpect(header().doesNotExist("Access-Control-Allow-Origin"));
        verifyNoInteractions(facilities, corners);
    }

    @Test
    void mixedPublicAndAdminControllerCannotWriteInProduction() throws Exception {
        for (String body : List.of("{}", """
                {"expectedRevision":0,"imageId":"00000000-0000-0000-0000-000000000001",
                 "points":[{"longitude":126.9,"latitude":37.5},{"longitude":126.91,"latitude":37.51}]}
                """)) {
            mvc.perform(post("/api/admin/layers/1/floor-plan-corners")
                            .contentType(MediaType.APPLICATION_JSON).content(body))
                    .andExpect(status().isNotFound());
            mvc.perform(post("/api/admin/layers/1/floor-plan-corners")
                            .header(KEY_HEADER, KEY).contentType(MediaType.APPLICATION_JSON).content(body))
                    .andExpect(status().isNotFound());
        }
        verifyNoInteractions(facilities, corners);
    }

    @Test
    void publicHalfOfMixedControllerRemainsAvailable() throws Exception {
        when(corners.get(1L)).thenReturn(new Response(1L, 0L, null, List.of()));
        mvc.perform(get("/api/layers/1/floor-plan-corners").header("Origin", "https://geojson.io"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.layerId").value(1))
                .andExpect(jsonPath("$.points").isEmpty())
                .andExpect(header().string("Access-Control-Allow-Origin", "https://geojson.io"));
        verify(corners).get(1L);
        verifyNoInteractions(facilities);
    }

    @Test
    void photoLookupRemainsPublicInProduction() throws Exception {
        UUID placeId = UUID.randomUUID();
        when(photos.get(placeId)).thenReturn(new PlacePhotosResponse(placeId, List.of()));
        mvc.perform(get("/api/places/{placeId}/photos", placeId))
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.placeId").value(placeId.toString()))
                .andExpect(jsonPath("$.photos").isEmpty());
        verify(photos).get(placeId);
    }

    @Test
    void swaggerAndOpenApiIncludingBundledWebjarAssetsAreUnavailable() throws Exception {
        Properties metadata = new Properties();
        try (var input = new ClassPathResource("META-INF/maven/org.webjars/swagger-ui/pom.properties")
                .getInputStream()) {
            metadata.load(input);
        }
        String version = metadata.getProperty("version");
        assertThat(version).isNotBlank();
        assertThat(new ClassPathResource("META-INF/resources/webjars/swagger-ui/" + version
                + "/index.html").exists()).isTrue();

        for (String path : List.of("/swagger-ui.html", "/swagger-ui/index.html",
                "/swagger-ui/swagger-ui.css", "/swagger-ui/swagger-ui-bundle.js",
                "/v3/api-docs", "/v3/api-docs.yaml", "/v3/api-docs/swagger-config",
                "/webjars/swagger-ui/index.html", "/webjars/swagger-ui/swagger-ui-bundle.js",
                "/webjars/swagger-ui/" + version + "/index.html",
                "/webjars/swagger-ui/" + version + "/swagger-ui-bundle.js")) {
            mvc.perform(get(path)).andExpect(status().isNotFound());
        }
    }

    @Configuration(proxyBeanMethods = false)
    @EnableAutoConfiguration(excludeName = {
            "org.springframework.boot.jdbc.autoconfigure.DataSourceAutoConfiguration",
            "org.springframework.boot.hibernate.autoconfigure.HibernateJpaAutoConfiguration",
            "org.springframework.boot.data.jpa.autoconfigure.DataJpaRepositoriesAutoConfiguration",
            "org.springframework.boot.flyway.autoconfigure.FlywayAutoConfiguration",
            "org.springframework.boot.elasticsearch.autoconfigure.ElasticsearchClientAutoConfiguration",
            "org.springframework.boot.elasticsearch.autoconfigure.ElasticsearchRestClientAutoConfiguration",
            "org.springframework.boot.data.elasticsearch.autoconfigure.DataElasticsearchAutoConfiguration",
            "org.springframework.boot.data.elasticsearch.autoconfigure.DataElasticsearchRepositoriesAutoConfiguration",
            "org.springframework.boot.data.elasticsearch.autoconfigure.DataElasticsearchReactiveRepositoriesAutoConfiguration"
    })
    @Import({ProductionApiExposureFilter.class, AdminApiSecurityFilter.class, WebConfig.class,
            OpenApiConfig.class, GlobalExceptionHandler.class, AdminFacilityController.class,
            FloorPlanCornerController.class, PlacePhotoController.class})
    static class WebApplication {
    }
}
