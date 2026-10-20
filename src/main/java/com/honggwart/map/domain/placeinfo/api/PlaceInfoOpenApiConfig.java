package com.honggwart.map.domain.placeinfo.api;

import io.swagger.v3.oas.models.media.ComposedSchema;
import io.swagger.v3.oas.models.media.Schema;
import java.util.List;
import org.springdoc.core.customizers.OpenApiCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class PlaceInfoOpenApiConfig {
    /** OpenAPI 3.1 needs a null branch: nullable=true alone cannot widen a $ref or enum. */
    @Bean
    OpenApiCustomizer placeInfoNullableReferences() {
        return api -> {
            Schema<?> place = api.getComponents().getSchemas().get("PlaceInfoResponse");
            if (place == null || place.getProperties() == null) return;
            for (String field : List.of("building", "facility", "introductionSource")) {
                Schema<?> value = (Schema<?>) place.getProperties().get(field);
                if (value == null) continue;
                value.setNullable(null);
                Schema<?> nullable = new ComposedSchema().addAnyOfItem(value)
                        .addAnyOfItem(new Schema<>().type("null"));
                place.addProperty(field, nullable);
            }
        };
    }
}
