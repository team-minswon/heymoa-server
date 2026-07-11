package com.heymoa.openapi

import com.heymoa.support.AbstractE2eTest
import io.restassured.RestAssured.given
import org.hamcrest.Matchers.equalTo
import org.hamcrest.Matchers.hasKey
import org.junit.jupiter.api.Test
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.context.TestPropertySource

@ActiveProfiles("test", "local")
@TestPropertySource(properties = ["spring.jpa.hibernate.ddl-auto=create-drop"])
class OpenApiE2eTest : AbstractE2eTest() {
    @Test
    fun `local에서는 OpenAPI 문서와 access cookie 보안 스키마를 제공한다`() {
        given()
            .get("/v3/api-docs")
            .then()
            .statusCode(200)
            .body("components.securitySchemes", hasKey("accessCookie"))
            .body("components.securitySchemes.accessCookie.type", equalTo("apiKey"))
            .body("components.securitySchemes.accessCookie.in", equalTo("cookie"))
            .body("components.securitySchemes.accessCookie.name", equalTo("access_token"))
    }

    @Test
    fun `현재 REST API 세 개를 모두 문서화한다`() {
        given()
            .get("/v3/api-docs")
            .then()
            .statusCode(200)
            .body("paths.'/v1/auth/refresh'.post.summary", equalTo("토큰 갱신"))
            .body("paths.'/v1/auth/logout'.post.summary", equalTo("로그아웃"))
            .body("paths.'/v1/users/me'.get.summary", equalTo("현재 사용자 조회"))
            .body("paths.'/v1/auth/refresh'.post.responses", hasKey("200"))
            .body("paths.'/v1/auth/refresh'.post.responses", hasKey("400"))
            .body("paths.'/v1/auth/refresh'.post.responses", hasKey("500"))
            .body("paths.'/v1/auth/logout'.post.responses", hasKey("200"))
            .body("paths.'/v1/auth/logout'.post.responses", hasKey("500"))
            .body("paths.'/v1/users/me'.get.responses", hasKey("200"))
            .body("paths.'/v1/users/me'.get.responses", hasKey("401"))
            .body("paths.'/v1/users/me'.get.responses", hasKey("404"))
            .body("paths.'/v1/users/me'.get.responses", hasKey("500"))
    }

    @Test
    fun `현재 사용자 API에만 access cookie 인증 요구사항을 문서화한다`() {
        given()
            .get("/v3/api-docs")
            .then()
            .statusCode(200)
            .body("paths.'/v1/users/me'.get.security[0]", hasKey("accessCookie"))
            .body("paths.'/v1/auth/refresh'.post.security", equalTo(null))
            .body("paths.'/v1/auth/logout'.post.security", equalTo(null))
    }
}
