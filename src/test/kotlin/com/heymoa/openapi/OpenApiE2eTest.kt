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
}
