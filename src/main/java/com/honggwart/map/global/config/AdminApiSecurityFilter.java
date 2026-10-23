package com.honggwart.map.global.config;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Profile;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

/** Small shared-account guard. Configure HONGGWART_ADMIN_API_KEY outside source control. */
@Component
@Profile("!prod")
public class AdminApiSecurityFilter extends OncePerRequestFilter {
    private final byte[] expected;
    public AdminApiSecurityFilter(@Value("${honggwart.admin.api-key:}") String key) {
        expected = key.getBytes(StandardCharsets.UTF_8);
    }
    @Override protected boolean shouldNotFilter(HttpServletRequest request) {
        return expected.length == 0 || !request.getRequestURI().startsWith("/api/admin/")
                || "OPTIONS".equals(request.getMethod());
    }
    @Override protected void doFilterInternal(HttpServletRequest req, HttpServletResponse res, FilterChain chain)
            throws ServletException, IOException {
        byte[] actual = java.util.Optional.ofNullable(req.getHeader("X-Honggwart-Admin-Key"))
                .orElse("").getBytes(StandardCharsets.UTF_8);
        if (actual.length != expected.length || !MessageDigest.isEqual(expected, actual)) {
            res.setStatus(401); res.setContentType(MediaType.APPLICATION_JSON_VALUE); res.setCharacterEncoding("UTF-8");
            res.getWriter().write("{\"error\":{\"code\":\"UNAUTHORIZED\",\"message\":\"관리자 API 키가 올바르지 않습니다\"}}");
            return;
        }
        chain.doFilter(req, res);
    }
}
