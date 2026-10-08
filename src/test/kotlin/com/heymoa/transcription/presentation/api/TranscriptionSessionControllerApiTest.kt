package com.heymoa.transcription.presentation.api

import com.heymoa.shared.domain.TranscriptionSessionEndReason
import com.heymoa.support.AbstractApiTest
import com.heymoa.support.fixture.Fixtures
import com.heymoa.support.fixture.TranscriptionSessionStore
import com.heymoa.transcription.domain.CaptureContract
import com.heymoa.transcription.domain.TranscriptionSession
import io.restassured.RestAssured.given
import org.hamcrest.Matchers.equalTo
import org.hamcrest.Matchers.notNullValue
import org.junit.jupiter.api.Test
import java.time.Instant

class TranscriptionSessionControllerApiTest(
    private val fixtures: Fixtures,
    private val sessionJpaRepository: TranscriptionSessionStore,
) : AbstractApiTest() {
    @Test
    fun `세션을 생성하면 READY 상태와 만료 시각을 반환한다`() {
        val fixture = fixtures.memberWithNote()

        given().cookie(cookieName(), accessToken(fixture.user))
            .post("/v1/notes/${fixture.note.id}/transcription-sessions")
            .then().statusCode(201)
            .body("data.sessionId", notNullValue())
            .body("data.status", equalTo("READY"))
            .body("data.readyExpiresAt", notNullValue())
    }

    // STOMP connect 헤더와 같은 값이고 DB 열 폭이 64 다. 넘으면 도메인에 닿기 전에 막는다
    @Test
    fun `탭 표시는 64자까지 받고 넘으면 400 이다`() {
        val fixture = fixtures.memberWithNote()
        val token = accessToken(fixture.user)

        given().cookie(cookieName(), token).contentType("application/json")
            .body("""{"clientInstanceId":"${"a".repeat(65)}"}""")
            .post("/v1/notes/${fixture.note.id}/transcription-sessions")
            .then().statusCode(400)
        given().cookie(cookieName(), token).contentType("application/json")
            .body("""{"clientInstanceId":"${"a".repeat(64)}"}""")
            .post("/v1/notes/${fixture.note.id}/transcription-sessions")
            .then().statusCode(201)
    }

    @Test
    fun `다른 사용자의 열린 세션이 있으면 여전히 409 다`() {
        val fixture = fixtures.memberWithNote()
        val other = fixtures.addMember(fixture.workspace, "다른 참여자")
        given().cookie(cookieName(), accessToken(fixture.user))
            .post("/v1/notes/${fixture.note.id}/transcription-sessions")
            .then().statusCode(201)

        given().cookie(cookieName(), accessToken(other))
            .post("/v1/notes/${fixture.note.id}/transcription-sessions")
            .then().statusCode(409)
    }

    @Test
    fun `세션 상태를 조회하면 종료 상태와 사유를 반환한다`() {
        val fixture = fixtures.memberWithNote()
        val now = Instant.parse("2026-07-13T00:00:00Z")
        val draft = TranscriptionSession.create(
            requireNotNull(fixture.note.id),
            null,
            now.plusSeconds(60),
        )
        draft.activate(now, 0, CaptureContract.SAMPLE_RATE, CaptureContract.CHANNEL_COUNT)
        draft.interrupt(TranscriptionSessionEndReason.CLIENT_DISCONNECTED, now.plusSeconds(10))
        val session = sessionJpaRepository.saveAndFlush(draft)

        given().cookie(cookieName(), accessToken(fixture.user))
            .get("/v1/transcription-sessions/${session.id}")
            .then().statusCode(200)
            .body("data.status", equalTo("INTERRUPTED"))
            .body("data.endReason", equalTo("CLIENT_DISCONNECTED"))
    }

    @Test
    fun `비멤버는 다른 노트의 세션을 조회할 수 없다`() {
        val owner = fixtures.memberWithNote()
        val outsider = fixtures.memberWithNote()
        val sessionId = given().cookie(cookieName(), accessToken(owner.user))
            .post("/v1/notes/${owner.note.id}/transcription-sessions")
            .then().statusCode(201).extract().path<String>("data.sessionId")

        given().cookie(cookieName(), accessToken(outsider.user))
            .get("/v1/transcription-sessions/$sessionId")
            .then().statusCode(404)
            .body("error.code", equalTo("WORKSPACE_NOT_FOUND"))
    }
}
