package com.heymoa.common.presentation.api.openapi

import io.swagger.v3.oas.models.Components
import io.swagger.v3.oas.models.OpenAPI
import io.swagger.v3.oas.models.info.Info
import io.swagger.v3.oas.models.security.SecurityScheme
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.context.annotation.Profile

@Configuration
@Profile("local")
class OpenApiConfig {
    @Bean
    fun openApi(): OpenAPI = OpenAPI()
        .info(
            Info()
                .title("Heymoa API")
                .version("v1")
                .description("Google 로그인 후 같은 local API origin에서 Try it out을 실행하세요."),
        ).components(
            Components().addSecuritySchemes(
                ACCESS_COOKIE_SCHEME,
                SecurityScheme()
                    .type(SecurityScheme.Type.APIKEY)
                    .`in`(SecurityScheme.In.COOKIE)
                    .name("access_token"),
            ),
        )

    companion object {
        const val ACCESS_COOKIE_SCHEME = "accessCookie"
    }
}
