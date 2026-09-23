package com.heymoa.note.presentation.api

import com.heymoa.support.AbstractApiTest
import com.heymoa.support.fixture.Fixtures
import io.restassured.RestAssured.given
import org.hamcrest.Matchers.equalTo
import org.junit.jupiter.api.Test

class NoteControllerApiTest(private val fixtures: Fixtures) : AbstractApiTest() {
    @Test
    fun `워크스페이스 노트 목록은 프로젝트를 가로질러 멤버에게만 보인다`() {
        val fixture = fixtures.memberWithNote(title = "출시 회의")
        val secondProject = fixtures.project(fixture.workspace, "운영")
        val secondNote = fixtures.note(secondProject, "운영 회의")
        val outsider = fixtures.user("외부인")
        val path = "/v1/workspaces/${fixture.workspace.id}/notes"

        given().cookie(cookieName(), accessToken(fixture.user))
            .get(path)
            .then().statusCode(200)
            .body("data.notes.size()", equalTo(2))
            .body("data.notes.noteId", org.hamcrest.Matchers.hasItems(fixture.note.id, secondNote.id))
            .body("data.notes.projectName", org.hamcrest.Matchers.hasItems(fixture.project.name, secondProject.name))

        given().cookie(cookieName(), accessToken(outsider))
            .get(path)
            .then().statusCode(404)
            .body("error.code", equalTo("WORKSPACE_NOT_FOUND"))
    }

    @Test
    fun `다른 워크스페이스 사용자는 노트를 조회할 수 없다`() {
        val owner = fixtures.memberWithNote()
        val outsider = fixtures.memberWithNote()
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
    fun `승인 근거가 된 회의는 삭제를 거부하고 노트를 남긴다`() {
        val f = fixtures.memberWithNote()
        val approved = fixtures.meetingApproval(f)

        given().cookie(cookieName(), accessToken(f.user))
            .delete("/v1/notes/${approved.noteId}")
            .then().statusCode(409)
            .body("error.code", equalTo("NOTE_APPROVED"))

        given().cookie(cookieName(), accessToken(f.user))
            .get("/v1/notes/${approved.noteId}")
            .then().statusCode(200)
    }

    @Test
    fun `잘못된 제목을 거부하고 형식이 아닌 경로 ID는 못 찾는다`() {
        val fixture = fixtures.memberWithNote()

        given().cookie(cookieName(), accessToken(fixture.user))
            .body(mapOf("title" to "   "))
            .post("/v1/projects/${fixture.project.id}/notes")
            .then().statusCode(400)

        given().cookie(cookieName(), accessToken(fixture.user))
            .get("/v1/notes/short")
            .then().statusCode(404)
            .body("error.code", equalTo("NOTE_NOT_FOUND"))
    }

    @Test
    fun `참여자를 교체하면 저장되고 워크스페이스 밖 사용자는 거부한다`() {
        val fixture = fixtures.memberWithNote()
        val teammate = fixtures.addMember(fixture.workspace, "동료")
        val outsider = fixtures.user("외부인")

        given().cookie(cookieName(), accessToken(fixture.user))
            .body(mapOf("userIds" to listOf(teammate.id)))
            .put("/v1/notes/${fixture.note.id}/participants")
            .then().statusCode(200)
            .body("data.participants.size()", equalTo(1))
            .body("data.participants[0].userId", equalTo(teammate.id))

        // 멤버십 조회가 목이 아니라 실제 DB를 타는 유일한 자리다. 단위 테스트는
        // WorkspaceMemberQueryDao를 목으로 세워 이 판정을 원리적으로 못 본다.
        given().cookie(cookieName(), accessToken(fixture.user))
            .body(mapOf("userIds" to listOf(outsider.id)))
            .put("/v1/notes/${fixture.note.id}/participants")
            .then().statusCode(400)
            .body("error.code", equalTo("NOT_WORKSPACE_MEMBER"))

        // 거부된 교체가 앞의 참여자를 지우지 않았는가 — 교체는 delete 후 insert라 여기가 급소다.
        given().cookie(cookieName(), accessToken(fixture.user))
            .get("/v1/notes/${fixture.note.id}")
            .then().statusCode(200)
            .body("data.participants[0].userId", equalTo(teammate.id))
    }
}
