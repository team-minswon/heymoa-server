package com.heymoa.openapi

import com.heymoa.support.AbstractE2eTest
import io.restassured.RestAssured.given
import org.junit.jupiter.api.Test
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.test.context.TestPropertySource

@SpringBootTest(
    webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
    properties = [
        "springdoc.api-docs.enabled=false",
        "springdoc.swagger-ui.enabled=false",
    ],
)
@TestPropertySource(properties = ["spring.jpa.hibernate.ddl-auto=create-drop"])
class OpenApiDisabledE2eTest : AbstractE2eTest() {
    @Test
    fun `springdoc을 비활성화하면 OpenAPI 문서가 노출되지 않는다`() {
        given()
            .get("/v3/api-docs")
            .then()
            .statusCode(404)
    }

    @Test
    fun `springdoc을 비활성화하면 Swagger UI가 노출되지 않는다`() {
        given()
            .redirects().follow(false)
            .get("/swagger-ui.html")
            .then()
            .statusCode(404)
    }
}
