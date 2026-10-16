package com.heymoa.support

import io.restassured.RestAssured
import io.restassured.specification.QueryableRequestSpecification
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class ApiTestDefaultsTest {
    @AfterEach
    fun cleanup() = RestAssured.reset()

    @Test
    fun `반복 초기화해도 요청 로그 필터가 누적되지 않는다`() {
        val fixture = object : AbstractApiTest() {}
        fixture.port = 8080
        repeat(3) { fixture.beforeEach() }
        val specification = RestAssured.requestSpecification as QueryableRequestSpecification
        assertEquals(1, specification.definedFilters.size)
        assertEquals(8080, specification.port)
    }
}
