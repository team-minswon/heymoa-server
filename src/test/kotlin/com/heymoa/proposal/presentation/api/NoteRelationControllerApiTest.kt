package com.heymoa.proposal.presentation.api

import com.heymoa.support.AbstractApiTest
import com.heymoa.support.fixture.Fixtures
import io.restassured.RestAssured.given
import org.hamcrest.Matchers.equalTo
import org.hamcrest.Matchers.nullValue
import org.junit.jupiter.api.Test

class NoteRelationControllerApiTest(private val fixtures: Fixtures) : AbstractApiTest() {
    @Test
    fun `다른 워크스페이스 사람은 노트의 관계를 못 찾는다`() {
        val f = fixtures.memberWithNote()
        val outsider = fixtures.memberWithNote()

        given().cookie(cookieName(), accessToken(outsider.user))
            .get("/v1/notes/${f.noteId}/relations")
            .then()
            .statusCode(404)
            .body("error.code", equalTo("WORKSPACE_NOT_FOUND"))
            .body("data", nullValue())
    }
}
