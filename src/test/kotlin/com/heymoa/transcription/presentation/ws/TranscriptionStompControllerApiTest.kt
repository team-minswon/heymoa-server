package com.heymoa.transcription.presentation.ws

import com.heymoa.note.domain.Note
import com.heymoa.support.AbstractApiTest
import com.heymoa.support.fixture.Fixtures
import com.heymoa.support.log.LogCapture
import com.heymoa.support.soniox.MockSoniox
import com.heymoa.support.stomp.TranscriptionSocket
import com.heymoa.support.stomp.TranscriptionSocketClient
import com.heymoa.support.stomp.TranscriptionSocketClient.Companion.ALLOWED_ORIGIN
import com.heymoa.transcription.application.TranscriptionStreamHandler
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
    fun `처음 붙으면 에포크 1과 아직 저장된 조각이 없음을 알린다`() {
        val fixture = fixtures.memberWithNote()
        val token = accessToken(fixture.user)
        val sessionId = createSession(fixture.note, token)

        connect(sessionId, token, ALLOWED_ORIGIN).use { socket ->
            val connected = socket.await("connected")

            assertThat(connected["sessionId"].asString()).isEqualTo(sessionId)
            assertThat(connected["epoch"].asInt()).isEqualTo(1)
            assertThat(connected["durableThroughSeq"].asInt()).isEqualTo(-1)
        }
    }

    @Test
    fun `같은 세션에 다시 붙으면 새 부착이 이기고 옛 소켓은 superseded 를 받는다`() {
        val fixture = fixtures.memberWithNote()
        val token = accessToken(fixture.user)
        val sessionId = createSession(fixture.note, token)
        connect(sessionId, token, ALLOWED_ORIGIN).use { first ->
            first.await("connected")
            connect(sessionId, token, ALLOWED_ORIGIN).use { second ->
                assertThat(second.await("connected")["epoch"].asInt()).isEqualTo(2)
                assertThat(first.await("superseded")["sessionId"].asString()).isEqualTo(sessionId)
            }
        }
        awaitStatus(sessionId, token, "ACTIVE", null)
    }

    @Test
    fun `다른 기기가 리스를 쥔 세션에는 붙지 못한다`() {
        val fixture = fixtures.memberWithNote()
        val token = accessToken(fixture.user)
        val sessionId = createSession(fixture.note, token)
        connect(sessionId, token, ALLOWED_ORIGIN, clientInstanceId = "laptop").use { first ->
            first.await("connected")
            connect(sessionId, token, ALLOWED_ORIGIN, clientInstanceId = "phone").use { rejected ->
                assertThat(rejected.await("error")["code"].asString()).isEqualTo("SESSION_NOT_CONNECTABLE")
                assertThat(first.messages).isEmpty()
            }
        }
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
    fun `브라우저가 끊겨도 세션은 ACTIVE 로 남고 저장된 final 은 그대로다`() {
        val fixture = fixtures.memberWithNote()
        val token = accessToken(fixture.user)
        val sessionId = createSession(fixture.note, token)
        val socket = connect(sessionId, token, ALLOWED_ORIGIN)
        socket.await("connected")
        socket.sendAudio(sessionId, byteArrayOf(0, 0))
        awaitSonioxConnection()
        MockSoniox.server.emitTokens(
            mapOf("text" to "저장된 전사", "start_ms" to 0, "end_ms" to 400, "is_final" to true),
            mapOf("text" to "<end>", "start_ms" to 400, "end_ms" to 400, "is_final" to true),
        )
        val final = socket.await("final")

        // 끊김 처리가 끝까지 돈 뒤에 본다. 고정 대기는 처리가 그보다 늦으면 아무것도 증명하지 못한다
        LogCapture(TranscriptionStreamHandler::class).use { logs ->
            socket.close()
            val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(15)
            while (logs.lines("전사 부착 종료 완료").none {
                    it.contains("sessionId=$sessionId") && it.contains("cause=detach")
                }
            ) {
                check(System.nanoTime() < deadline) { "끊긴 부착이 15초 안에 끝나지 않았습니다." }
                Thread.sleep(20)
            }
        }

        awaitStatus(sessionId, token, "ACTIVE", null)
        assertThat(segmentJpaRepository.existsById(final["segmentId"].asString())).isTrue()
    }

    @Test
    fun `업체 오류는 세션을 끝내지 않고 전사만 DEGRADED 로 알린다`() {
        val fixture = fixtures.memberWithNote()
        val token = accessToken(fixture.user)
        val sessionId = createSession(fixture.note, token)

        connect(sessionId, token, ALLOWED_ORIGIN).use { socket ->
            socket.await("connected")
            socket.sendAudio(sessionId, byteArrayOf(0, 0))
            awaitSonioxConnection()
            MockSoniox.server.emitError(401, "invalid api key", "unauthenticated")

            assertThat(socket.await("capture_state")["state"].asString()).isEqualTo("DEGRADED")
            awaitStatus(sessionId, token, "ACTIVE", null)
        }
    }

    private fun awaitSonioxConnection() {
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(3)
        while (MockSoniox.server.connectionCount() == 0 && System.nanoTime() < deadline) Thread.sleep(20)
        MockSoniox.server.takeConfig()
    }

    private fun createSession(note: Note, token: String): String = given()
        .cookie(cookieName(), token)
        .post("/v1/notes/${note.id}/transcription-sessions")
        .then().statusCode(201)
        .extract().path("data.sessionId")

    private fun connect(
        sessionId: String,
        token: String?,
        origin: String,
        clientInstanceId: String? = null,
    ): TranscriptionSocket = socketClient.connect(
        sessionId,
        token?.let {
            "${cookieName()}=$it"
        },
        origin,
        clientInstanceId,
    )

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
