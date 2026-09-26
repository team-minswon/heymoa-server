package com.heymoa.transcription.presentation.api

import com.heymoa.support.AbstractApiTest
import com.heymoa.support.fixture.Fixtures
import com.heymoa.transcription.domain.CaptureContract
import com.heymoa.transcription.domain.TranscriptSegment
import com.heymoa.transcription.domain.TranscriptionSession
import com.heymoa.transcription.domain.TranscriptionSessionEndReason
import com.heymoa.transcription.infra.persistence.TranscriptSegmentJpaRepository
import com.heymoa.transcription.infra.persistence.TranscriptionSessionJpaRepository
import io.restassured.RestAssured.given
import org.hamcrest.Matchers.equalTo
import org.hamcrest.Matchers.notNullValue
import org.hamcrest.Matchers.nullValue
import org.junit.jupiter.api.Test
import java.time.Instant

class TranscriptionSessionControllerApiTest(
    private val fixtures: Fixtures,
    private val sessionJpaRepository: TranscriptionSessionJpaRepository,
    private val segmentJpaRepository: TranscriptSegmentJpaRepository,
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
    fun `같은 사용자가 다시 시작하면 열린 세션을 새로 만들지 않고 200 으로 돌려준다`() {
        val fixture = fixtures.memberWithNote()
        val token = accessToken(fixture.user)
        val first: String = given().cookie(cookieName(), token)
            .post("/v1/notes/${fixture.note.id}/transcription-sessions")
            .then().statusCode(201)
            .extract().path("data.sessionId")

        given().cookie(cookieName(), token)
            .post("/v1/notes/${fixture.note.id}/transcription-sessions")
            .then().statusCode(200)
            .body("data.sessionId", equalTo(first))
            .body("data.status", equalTo("READY"))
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
        val session = TranscriptionSession.create(
            requireNotNull(fixture.note.id),
            null,
            now.plusSeconds(60),
        )
        session.activate(now, 0, CaptureContract.SAMPLE_RATE, CaptureContract.CHANNEL_COUNT)
        session.interrupt(TranscriptionSessionEndReason.CLIENT_DISCONNECTED, now.plusSeconds(10))
        sessionJpaRepository.saveAndFlush(session)

        given().cookie(cookieName(), accessToken(fixture.user))
            .get("/v1/transcription-sessions/${session.id}")
            .then().statusCode(200)
            .body("data.status", equalTo("INTERRUPTED"))
            .body("data.endReason", equalTo("CLIENT_DISCONNECTED"))
    }

    @Test
    fun `노트의 현재 전사 세션을 조회한다`() {
        val fixture = fixtures.memberWithNote()
        val session = TranscriptionSession.create(
            requireNotNull(fixture.note.id),
            null,
            Instant.now().plusSeconds(300),
        )
        sessionJpaRepository.saveAndFlush(session)

        given().cookie(cookieName(), accessToken(fixture.user))
            .get("/v1/notes/${fixture.note.id}/transcription-sessions/current")
            .then().statusCode(200)
            .body("data.sessionId", equalTo(session.id))
            .body("data.status", equalTo("READY"))
    }

    @Test
    fun `만료된 READY 세션은 현재 세션으로 반환하지 않는다`() {
        val fixture = fixtures.memberWithNote()
        val session = TranscriptionSession.create(
            requireNotNull(fixture.note.id),
            null,
            Instant.parse("2026-07-13T00:01:00Z"),
        )
        sessionJpaRepository.saveAndFlush(session)

        given().cookie(cookieName(), accessToken(fixture.user))
            .get("/v1/notes/${fixture.note.id}/transcription-sessions/current")
            .then().statusCode(200)
            .body("data", nullValue())
    }

    @Test
    fun `현재 전사 세션이 없으면 데이터가 null이다`() {
        val fixture = fixtures.memberWithNote()

        given().cookie(cookieName(), accessToken(fixture.user))
            .get("/v1/notes/${fixture.note.id}/transcription-sessions/current")
            .then().statusCode(200)
            .body("data", nullValue())
    }

    @Test
    fun `현재 전사 세션이 없어도 비멤버는 다른 노트를 조회할 수 없다`() {
        val owner = fixtures.memberWithNote()
        val outsider = fixtures.memberWithNote()

        given().cookie(cookieName(), accessToken(outsider.user))
            .get("/v1/notes/${owner.note.id}/transcription-sessions/current")
            .then().statusCode(404)
            .body("error.code", equalTo("WORKSPACE_NOT_FOUND"))
    }

    @Test
    fun `노트 전사는 여러 세션의 확정 구간을 반환한다`() {
        val fixture = fixtures.memberWithNote()
        val now = Instant.parse("2026-07-13T00:00:00Z")
        val session = TranscriptionSession.create(
            requireNotNull(fixture.note.id),
            null,
            now.plusSeconds(60),
        )
        session.activate(now, 0, CaptureContract.SAMPLE_RATE, CaptureContract.CHANNEL_COUNT)
        session.complete(now.plusSeconds(10))
        sessionJpaRepository.saveAndFlush(session)
        segmentJpaRepository.saveAndFlush(
            TranscriptSegment.create(requireNotNull(session.id), session.noteId, 1, "확정", 0, 1000),
        )

        given().cookie(cookieName(), accessToken(fixture.user))
            .get("/v1/notes/${fixture.note.id}/transcript")
            .then().statusCode(200)
            .body("data.segments.size()", equalTo(1))
            .body("data.segments[0].text", equalTo("확정"))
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
