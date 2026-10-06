package com.honggwart.map.global.config;

import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.CorsRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

@Configuration
public class WebConfig implements WebMvcConfigurer {
    @Override public void addCorsMappings(CorsRegistry registry) {
        registry.addMapping("/api/layers/*/floor-plan-corners")
                .allowedOriginPatterns("chrome-extension://*", "http://localhost:*", "https://geojson.io")
                .allowedMethods("GET", "OPTIONS")
                .allowedHeaders("Content-Type");
        registry.addMapping("/api/admin/**")
                .allowedOriginPatterns("chrome-extension://*", "http://localhost:*", "https://geojson.io")
                .allowedMethods("GET", "POST", "PUT", "DELETE", "OPTIONS")
                .allowedHeaders("Content-Type", "X-Honggwart-Admin-Key", "If-None-Match")
                .exposedHeaders("ETag");
    }
}
