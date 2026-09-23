package com.heymoa.transcription.presentation.ws

import com.heymoa.note.domain.Note
import com.heymoa.support.AbstractApiTest
import com.heymoa.support.fixture.Fixtures
import com.heymoa.support.soniox.MockSoniox
import com.heymoa.support.stomp.TranscriptionSocket
import com.heymoa.support.stomp.TranscriptionSocketClient
import com.heymoa.support.stomp.TranscriptionSocketClient.Companion.ALLOWED_ORIGIN
import com.heymoa.transcription.infra.persistence.TranscriptSegmentJpaRepository
import io.restassured.RestAssured.given
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import java.util.concurrent.TimeUnit

/**
 * STOMP 엔드포인트 자체를 본다 — handshake 인가, 프로토콜 오류, 비정상 종료.
 *
 * **정상 전사 흐름은 여기 없다.** 그것은 REST 넷과 STOMP를 잇는 흐름이라
 * `TranscriptionAcceptanceTest`가 본다.
 */
class TranscriptionStompControllerApiTest(
    private val fixtures: Fixtures,
    private val segmentJpaRepository: TranscriptSegmentJpaRepository,
    private val socketClient: TranscriptionSocketClient,
) : AbstractApiTest() {
    @Test
    fun `인증 쿠키가 없으면 STOMP handshake를 거부한다`() {
        val fixture = fixtures.memberWithNote()
        val sessionId = createSession(fixture.note, accessToken(fixture.user))

        assertThatThrownBy { connect(sessionId, null, ALLOWED_ORIGIN) }
    }

    @Test
    fun `허용되지 않은 Origin은 STOMP handshake를 거부한다`() {
        val fixture = fixtures.memberWithNote()
        val token = accessToken(fixture.user)
        val sessionId = createSession(fixture.note, token)

        assertThatThrownBy { connect(sessionId, token, "https://evil.example") }
    }

    @Test
    fun `다른 워크스페이스 사용자의 세션 연결을 거부한다`() {
        val owner = fixtures.memberWithNote()
        val outsider = fixtures.memberWithNote()
        val sessionId = createSession(owner.note, accessToken(owner.user))
        connect(sessionId, accessToken(outsider.user), ALLOWED_ORIGIN).use { rejected ->
            // 남의 워크스페이스 사람은 노트 멤버 검사에서 막힌다 — 세션 소유자 검사 이전이다.
            assertThat(rejected.await("error")["code"].asString()).isEqualTo("SESSION_NOT_CONNECTABLE")
        }
    }

    @Test
    fun `같은 워크스페이스 멤버라도 다른 사람의 녹음 연결은 소유자 사유로 거부한다`() {
        val owner = fixtures.memberWithNote()
        val other = fixtures.addMember(owner.workspace, "다른 참여자")
        val ownerToken = accessToken(owner.user)
        val sessionId = createSession(owner.note, ownerToken)

        connect(sessionId, accessToken(other), ALLOWED_ORIGIN).use { rejected ->
            assertThat(rejected.await("error")["code"].asString()).isEqualTo("NOT_SESSION_OWNER")
        }
        // 연결 거절만으로 소유자의 READY 세션이 중단되면 이후 정상 연결도 못 한다.
        given().cookie(cookieName(), ownerToken)
            .get("/v1/transcription-sessions/$sessionId")
            .then().statusCode(200)
            .body("data.status", org.hamcrest.Matchers.equalTo("READY"))
    }

    @Test
    fun `같은 전사 세션의 두 번째 STOMP 연결만 거부한다`() {
        val fixture = fixtures.memberWithNote()
        val token = accessToken(fixture.user)
        val sessionId = createSession(fixture.note, token)
        connect(sessionId, token, ALLOWED_ORIGIN).use { first ->
            first.await("connected")
            connect(sessionId, token, ALLOWED_ORIGIN).use { rejected ->
                // **거절과 장애를 가른다.** 전에는 둘 다 `STT_CONNECTION_FAILED` 라 화면이
                // 「업체가 죽었다」로 읽고 재연결을 돌았다 — 재시도해도 같은 거절인데.
                assertThat(rejected.await("error")["code"].asString()).isEqualTo("SESSION_NOT_CONNECTABLE")
                assertThat(first.messages).isEmpty()
            }
        }
        awaitStatus(sessionId, token, "INTERRUPTED", "CLIENT_DISCONNECTED")
    }

    @Test
    fun `잘못된 PCM body는 오류 event로 세션을 중단한다`() {
        listOf(byteArrayOf(0), byteArrayOf()).forEach { invalidAudio ->
            val fixture = fixtures.memberWithNote()
            val token = accessToken(fixture.user)
            val sessionId = createSession(fixture.note, token)
            connect(sessionId, token, ALLOWED_ORIGIN).use { socket ->
                socket.await("connected")
                socket.sendAudio(sessionId, invalidAudio)

                assertThat(socket.await("error")["code"].asString()).isEqualTo("INVALID_AUDIO_FRAME")
                awaitStatus(sessionId, token, "INTERRUPTED", "CLIENT_PROTOCOL_ERROR")
            }
        }
    }

    @Test
    fun `브라우저 disconnect는 저장된 final을 유지하고 세션을 중단한다`() {
        val fixture = fixtures.memberWithNote()
        val token = accessToken(fixture.user)
        val sessionId = createSession(fixture.note, token)
        MockSoniox.server.enqueueTranscript(emptyList(), "저장된 전사")
        val socket = connect(sessionId, token, ALLOWED_ORIGIN)
        socket.await("connected")
        socket.sendAudio(sessionId, byteArrayOf(0, 0))
        // 브라우저가 확정 시점을 정하지 않는다 (APP-416·417). 업체가 발화 끝을 스스로 낸다
        MockSoniox.server.emitTokens(
            mapOf("text" to "저장된 전사", "start_ms" to 0, "end_ms" to 400, "is_final" to true),
            mapOf("text" to "<end>", "start_ms" to 400, "end_ms" to 400, "is_final" to true),
        )
        val final = socket.await("final")

        socket.close()

        awaitStatus(sessionId, token, "INTERRUPTED", "CLIENT_DISCONNECTED")
        assertThat(segmentJpaRepository.existsById(final["segmentId"].asString())).isTrue()
    }

    @Test
    fun `ElevenLabs failure는 오류 event로 세션을 중단한다`() {
        val fixture = fixtures.memberWithNote()
        val token = accessToken(fixture.user)
        val sessionId = createSession(fixture.note, token)

        connect(sessionId, token, ALLOWED_ORIGIN).use { socket ->
            socket.await("connected")
            socket.sendAudio(sessionId, byteArrayOf(0, 0))
            MockSoniox.server.emitError(500, "upstream failed")

            assertThat(socket.await("error")["code"].asString()).isEqualTo("STT_TRANSCRIPTION_FAILED")
            awaitStatus(sessionId, token, "INTERRUPTED", "STT_PROVIDER_ERROR")
        }
    }

    private fun createSession(note: Note, token: String): String = given()
        .cookie(cookieName(), token)
        .post("/v1/notes/${note.id}/transcription-sessions")
        .then().statusCode(201)
        .extract().path("data.sessionId")

    private fun connect(sessionId: String, token: String?, origin: String): TranscriptionSocket =
        socketClient.connect(sessionId, token?.let { "${cookieName()}=$it" }, origin)

    private fun awaitStatus(sessionId: String, token: String, status: String, endReason: String?) {
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(3)
        while (System.nanoTime() < deadline) {
            val response = given().cookie(cookieName(), token)
                .get("/v1/transcription-sessions/$sessionId")
            if (response.path<String>("data.status") == status) {
                assertThat(response.path<String?>("data.endReason")).isEqualTo(endReason)
                return
            }
            Thread.sleep(50)
        }
        error("전사 세션이 $status 상태가 되지 않았습니다.")
    }
}
