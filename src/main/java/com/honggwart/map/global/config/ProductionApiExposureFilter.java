package com.honggwart.map.global.config;

import java.io.IOException;
import java.util.List;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Profile;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.util.ServletRequestPathUtils;
import org.springframework.web.util.pattern.PathPattern;
import org.springframework.web.util.pattern.PathPatternParser;

/**
 * Production never serves API documentation. The admin API is served only when an admin key is
 * configured, in which case {@link AdminApiSecurityFilter} checks it on every request.
 */
@Component
@Profile("prod")
@Order(Ordered.HIGHEST_PRECEDENCE + 10)
public class ProductionApiExposureFilter extends OncePerRequestFilter {
    private static final List<PathPattern> DOCUMENTATION_PATHS = List.of(
            "/v3/api-docs/**",
            "/v3/api-docs.yaml",
            "/swagger-ui.html",
            "/swagger-ui/**",
            "/webjars/swagger-ui/**"
    ).stream().map(PathPatternParser.defaultInstance::parse).toList();

    private final boolean adminKeyConfigured;

    public ProductionApiExposureFilter(@Value("${honggwart.admin.api-key:}") String adminKey) {
        adminKeyConfigured = !adminKey.isBlank();
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        // Use MVC's decoded path segments and matrix-parameter handling, relative to the context path.
        var path = ServletRequestPathUtils.parse(request).pathWithinApplication();
        if (DOCUMENTATION_PATHS.stream().anyMatch(pattern -> pattern.matches(path))
                || (!adminKeyConfigured && AdminApiSecurityFilter.ADMIN_PATHS.matches(path))) {
            response.setStatus(HttpServletResponse.SC_NOT_FOUND);
            return;
        }
        chain.doFilter(request, response);
    }
}
