package com.honggwart.map.global.config;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

class ProductionApiExposureFilterTest {
    private final ProductionApiExposureFilter filter = new ProductionApiExposureFilter("");

    @ParameterizedTest
    @ValueSource(strings = {"GET", "HEAD", "POST", "PUT", "PATCH", "DELETE", "OPTIONS", "TRACE"})
    void hidesAdminApiForEveryMethodWhenNoKeyIsConfigured(String method) throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest(method, "/api/admin/layers");
        request.addHeader("X-Honggwart-Admin-Key", "secret");
        assertBlocked(request);
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "/api/admin", "/api/admin/", "/api/admin/layers/1/floor-plan-corners",
            "/api;v=1/admin/layers", "/api/admin;v=1/layers", "/%61pi/admin/layers", "/api/%61dmin/layers",
            "/v3/api-docs", "/v3/api-docs.yaml", "/v3/api-docs/swagger-config",
            "/swagger-ui.html", "/swagger-ui/index.html", "/swagger-ui/swagger-ui-bundle.js",
            "/webjars/swagger-ui/index.html", "/webjars/swagger-ui/5.32.2/index.html"
    })
    void blocksPrivatePathsWithAndWithoutContextPath(String path) throws Exception {
        assertBlocked(new MockHttpServletRequest("GET", path));

        MockHttpServletRequest contextualRequest = new MockHttpServletRequest("GET", "/honggwart" + path);
        contextualRequest.setContextPath("/honggwart");
        assertBlocked(contextualRequest);
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "/api/search/autocomplete", "/api/route", "/api/facilities", "/api/nodes/1",
            "/api/layers/1/floor-plan-corners", "/api/administer", "/api/admin-info"
    })
    void passesPublicPathsToTheApplication(String path) throws Exception {
        MockHttpServletResponse response = new MockHttpServletResponse();
        filter.doFilter(new MockHttpServletRequest("GET", path), response,
                (req, res) -> response.setStatus(204));
        assertThat(response.getStatus()).isEqualTo(204);
    }

    @ParameterizedTest
    @ValueSource(strings = {"/api/admin/layers", "/api/%61dmin/layers"})
    void leavesAdminPathsToTheKeyCheckWhenAKeyIsConfigured(String path) throws Exception {
        MockHttpServletResponse response = new MockHttpServletResponse();
        new ProductionApiExposureFilter("secret").doFilter(new MockHttpServletRequest("GET", path), response,
                (req, res) -> response.setStatus(204));
        assertThat(response.getStatus()).isEqualTo(204);
    }

    @ParameterizedTest
    @ValueSource(strings = {"/v3/api-docs", "/swagger-ui/index.html"})
    void hidesDocumentationEvenWhenAKeyIsConfigured(String path) throws Exception {
        MockHttpServletResponse response = new MockHttpServletResponse();
        new ProductionApiExposureFilter("secret").doFilter(new MockHttpServletRequest("GET", path), response,
                (req, res) -> { throw new AssertionError("Documentation request reached the application"); });
        assertThat(response.getStatus()).isEqualTo(404);
    }

    private void assertBlocked(MockHttpServletRequest request) throws Exception {
        MockHttpServletResponse response = new MockHttpServletResponse();
        filter.doFilter(request, response, (req, res) -> {
            throw new AssertionError("Private request reached the application: " + request.getRequestURI());
        });
        assertThat(response.getStatus()).isEqualTo(404);
        assertThat(response.getContentAsString()).isEmpty();
    }
}
