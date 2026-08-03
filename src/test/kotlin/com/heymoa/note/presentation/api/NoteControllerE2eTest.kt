package com.heymoa.note.presentation.api

import com.heymoa.support.AbstractE2eTest
import com.heymoa.support.fixture.Fixtures
import io.restassured.RestAssured.given
import org.hamcrest.Matchers.equalTo
import org.junit.jupiter.api.Test

class NoteControllerE2eTest(private val fixtures: Fixtures) : AbstractE2eTest() {
    @Test
    fun `다른 워크스페이스 사용자는 노트를 조회할 수 없다`() {
        val owner = saveFixture()
        val outsider = saveFixture()
        val noteId = given().cookie(cookieName(), accessToken(owner.user))
            .body(mapOf("title" to "비공개 회의"))
            .post("/v1/projects/${owner.project.id}/notes")
            .then().statusCode(201).extract().path<String>("data.noteId")

        given().cookie(cookieName(), accessToken(outsider.user))
            .get("/v1/notes/$noteId")
            .then().statusCode(404)
            .body("error.code", equalTo("WORKSPACE_NOT_FOUND"))
    }

    @Test
    fun `잘못된 제목과 경로 ID를 거부한다`() {
        val fixture = saveFixture()

        given().cookie(cookieName(), accessToken(fixture.user))
            .body(mapOf("title" to "   "))
            .post("/v1/projects/${fixture.project.id}/notes")
            .then().statusCode(400)

        given().cookie(cookieName(), accessToken(fixture.user))
            .get("/v1/notes/short")
            .then().statusCode(400)
    }

    @Test
    fun `인증 쿠키가 없으면 노트 조회를 거부한다`() {
        given().get("/v1/notes/0HZX2K7M9Q4AB")
            .then().statusCode(401)
            .body("error.code", equalTo("UNAUTHORIZED"))
    }

    private fun saveFixture() = fixtures.memberWithNote()
}
