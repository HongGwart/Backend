package com.honggwart.map.global.config;

import static org.assertj.core.api.Assertions.assertThat;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

class AdminApiSecurityFilterTest {
    @Test void configuredKeyProtectsAdminApis() throws Exception {
        AdminApiSecurityFilter filter=new AdminApiSecurityFilter("secret");
        MockHttpServletRequest denied=new MockHttpServletRequest("GET","/api/admin/layers");
        MockHttpServletResponse deniedResponse=new MockHttpServletResponse();
        filter.doFilter(denied,deniedResponse,(request,response)->{});
        assertThat(deniedResponse.getStatus()).isEqualTo(401);

        MockHttpServletRequest allowed=new MockHttpServletRequest("GET","/api/admin/layers");
        allowed.addHeader("X-Honggwart-Admin-Key","secret");
        MockHttpServletResponse allowedResponse=new MockHttpServletResponse();
        filter.doFilter(allowed,allowedResponse,(request,response)->allowedResponse.setStatus(204));
        assertThat(allowedResponse.getStatus()).isEqualTo(204);
    }

    @ParameterizedTest
    @ValueSource(strings = {"/api/admin", "/api/admin/layers", "/api/%61dmin/layers", "/%61pi/admin/layers",
            "/api;v=1/admin/layers", "/api/admin;v=1/layers"})
    void encodedAdminPathsCannotSkipTheKey(String path) throws Exception {
        MockHttpServletResponse response = new MockHttpServletResponse();
        new AdminApiSecurityFilter("secret").doFilter(new MockHttpServletRequest("GET", path), response,
                (request, res) -> { throw new AssertionError("Unauthenticated request reached the application"); });
        assertThat(response.getStatus()).isEqualTo(401);
    }

    @ParameterizedTest
    @ValueSource(strings = {"/api/route", "/api/administer", "/api/admin-info"})
    void publicPathsNeedNoKey(String path) throws Exception {
        MockHttpServletResponse response = new MockHttpServletResponse();
        new AdminApiSecurityFilter("secret").doFilter(new MockHttpServletRequest("GET", path), response,
                (request, res) -> response.setStatus(204));
        assertThat(response.getStatus()).isEqualTo(204);
    }
}
