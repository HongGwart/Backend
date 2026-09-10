package com.honggwart.map.global.config;

import org.springframework.context.annotation.Configuration;
import io.swagger.v3.oas.annotations.OpenAPIDefinition;
import io.swagger.v3.oas.annotations.info.Info;
import io.swagger.v3.oas.annotations.security.SecurityScheme;
import io.swagger.v3.oas.annotations.enums.SecuritySchemeType;
import io.swagger.v3.oas.annotations.enums.SecuritySchemeIn;

@Configuration
@OpenAPIDefinition(info = @Info(title = "HongGwart API", version = "v1",
        description = "교내 지도 검색·길찾기 및 관리자 편집 API. 관리자 API 실행 시 Authorize에 관리자 API 키를 입력하세요."))
@SecurityScheme(name = "adminApiKey", type = SecuritySchemeType.APIKEY,
        in = SecuritySchemeIn.HEADER, paramName = "X-Honggwart-Admin-Key")
public class OpenApiConfig {
}
