package com.honggwart.map.global.config;

import static org.assertj.core.api.Assertions.assertThat;
import org.junit.jupiter.api.Test;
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
}
