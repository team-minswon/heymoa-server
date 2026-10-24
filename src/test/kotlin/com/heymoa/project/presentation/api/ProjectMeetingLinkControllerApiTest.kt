package com.heymoa.project.presentation.api

import com.heymoa.support.AbstractApiTest
import com.heymoa.support.fixture.Fixtures
import io.restassured.RestAssured.given
import org.hamcrest.Matchers.equalTo
import org.hamcrest.Matchers.nullValue
import org.junit.jupiter.api.Test

class ProjectMeetingLinkControllerApiTest(private val fixtures: Fixtures) : AbstractApiTest() {
    @Test
    fun `다른 워크스페이스 사람은 프로젝트의 회의 연결을 못 찾는다`() {
        val f = fixtures.memberWithNote()
        val outsider = fixtures.memberWithNote()

        given().cookie(cookieName(), accessToken(outsider.user))
            .get("/v1/projects/${f.projectId}/meeting-links")
            .then()
            .statusCode(404)
            .body("error.code", equalTo("WORKSPACE_NOT_FOUND"))
            .body("data", nullValue())
    }
}
