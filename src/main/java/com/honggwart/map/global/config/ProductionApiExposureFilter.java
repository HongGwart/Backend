package com.honggwart.map.global.config;

import java.io.IOException;
import java.util.List;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.context.annotation.Profile;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.util.ServletRequestPathUtils;
import org.springframework.web.util.pattern.PathPattern;
import org.springframework.web.util.pattern.PathPatternParser;

/** Production never serves admin APIs or API documentation, even with a valid admin key. */
@Component
@Profile("prod")
@Order(Ordered.HIGHEST_PRECEDENCE + 10)
public class ProductionApiExposureFilter extends OncePerRequestFilter {
    private static final List<PathPattern> PRIVATE_PATHS = List.of(
            "/api/admin/**",
            "/v3/api-docs/**",
            "/v3/api-docs.yaml",
            "/swagger-ui.html",
            "/swagger-ui/**",
            "/webjars/swagger-ui/**"
    ).stream().map(PathPatternParser.defaultInstance::parse).toList();

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        // Use MVC's decoded path segments and matrix-parameter handling, relative to the context path.
        var path = ServletRequestPathUtils.parse(request).pathWithinApplication();
        if (PRIVATE_PATHS.stream().anyMatch(pattern -> pattern.matches(path))) {
            response.setStatus(HttpServletResponse.SC_NOT_FOUND);
            return;
        }
        chain.doFilter(request, response);
    }
}
