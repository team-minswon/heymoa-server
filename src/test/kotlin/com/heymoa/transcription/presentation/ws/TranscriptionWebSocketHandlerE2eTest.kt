package com.heymoa.transcription.presentation.ws

import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.ObjectMapper
import com.heymoa.auth.application.TokenProvider
import com.heymoa.common.presentation.api.security.AuthProperties
import com.heymoa.note.domain.Note
import com.heymoa.note.infra.persistence.NoteJpaRepository
import com.heymoa.project.domain.Project
import com.heymoa.project.infra.persistence.ProjectJpaRepository
import com.heymoa.support.AbstractE2eTest
import com.heymoa.transcription.application.PersistFinalTranscriptHandler
import com.heymoa.transcription.infra.persistence.TranscriptSegmentJpaRepository
import com.heymoa.user.domain.User
import com.heymoa.user.infra.persistence.UserJpaRepository
import com.heymoa.workspace.domain.Workspace
import com.heymoa.workspace.domain.WorkspaceMember
import com.heymoa.workspace.domain.WorkspaceMemberRole
import com.heymoa.workspace.infra.persistence.WorkspaceJpaRepository
import com.heymoa.workspace.infra.persistence.WorkspaceMemberJpaRepository
import com.ninjasquad.springmockk.SpykBean
import io.mockk.every
import io.restassured.RestAssured.given
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.hamcrest.Matchers.equalTo
import org.junit.jupiter.api.Test
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.http.HttpHeaders
import org.springframework.web.socket.BinaryMessage
import org.springframework.web.socket.CloseStatus
import org.springframework.web.socket.TextMessage
import org.springframework.web.socket.WebSocketHttpHeaders
import org.springframework.web.socket.WebSocketSession
import org.springframework.web.socket.client.standard.StandardWebSocketClient
import org.springframework.web.socket.handler.TextWebSocketHandler
import java.net.URI
import java.util.UUID
import java.util.concurrent.BlockingQueue
import java.util.concurrent.CompletableFuture
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

class TranscriptionWebSocketHandlerE2eTest(
    private val workspaceJpaRepository: WorkspaceJpaRepository,
    private val memberJpaRepository: WorkspaceMemberJpaRepository,
    private val userJpaRepository: UserJpaRepository,
    private val projectJpaRepository: ProjectJpaRepository,
    private val noteJpaRepository: NoteJpaRepository,
    private val segmentJpaRepository: TranscriptSegmentJpaRepository,
    private val tokenProvider: TokenProvider,
    private val authProperties: AuthProperties,
    private val objectMapper: ObjectMapper,
) : AbstractE2eTest() {
    private val client = StandardWebSocketClient()

    @SpykBean
    private lateinit var persistFinalTranscriptHandler: PersistFinalTranscriptHandler

    @Test
    fun `음성을 전송하면 확정 전사를 저장한 뒤 완료한다`() {
        val fixture = saveFixture()
        val token = accessToken(fixture.user)
        val sessionId = createSession(fixture.note, token)
        val socket = connect(sessionId, token, ALLOWED_ORIGIN)
        try {
            assertThat(awaitType(socket, "connected")["sessionId"].asText()).isEqualTo(sessionId)

            socket.session.sendMessage(BinaryMessage(byteArrayOf(1)))
            assertThat(awaitType(socket, "partial")["text"].asText()).isNotBlank()
            socket.session.sendMessage(BinaryMessage(byteArrayOf(2)))
            val final = awaitType(socket, "final")

            assertThat(segmentJpaRepository.existsById(final["segmentId"].asText())).isTrue()

            socket.session.sendMessage(TextMessage("""{"type":"stop"}"""))
            awaitType(socket, "completed")

            given().cookie(cookieName(), token)
                .get("/v1/transcription-sessions/$sessionId")
                .then().statusCode(200)
                .body("data.status", equalTo("COMPLETED"))

            given().cookie(cookieName(), token)
                .get("/v1/notes/${fixture.note.id}/transcript")
                .then().statusCode(200)
                .body("data.segments[0].text", equalTo(final["text"].asText()))
        } finally {
            if (socket.session.isOpen) socket.session.close()
        }
    }

    @Test
    fun `인증 쿠키가 없으면 WebSocket handshake를 거부한다`() {
        val fixture = saveFixture()
        val sessionId = createSession(fixture.note, accessToken(fixture.user))

        assertThatThrownBy { connect(sessionId, null, ALLOWED_ORIGIN) }
    }

    @Test
    fun `허용되지 않은 Origin은 handshake를 거부한다`() {
        val fixture = saveFixture()
        val token = accessToken(fixture.user)
        val sessionId = createSession(fixture.note, token)

        assertThatThrownBy { connect(sessionId, token, "https://evil.example") }
    }

    @Test
    fun `다른 워크스페이스 사용자의 세션 연결을 거부한다`() {
        val owner = saveFixture()
        val outsider = saveFixture()
        val sessionId = createSession(owner.note, accessToken(owner.user))

        val rejected = connect(sessionId, accessToken(outsider.user), ALLOWED_ORIGIN)

        assertThat(rejected.closed.get(3, TimeUnit.SECONDS)).isNotEqualTo(CloseStatus.NORMAL)
        assertThat(rejected.messages).isEmpty()
    }

    @Test
    fun `같은 세션의 두 번째 socket을 거부한다`() {
        val fixture = saveFixture()
        val token = accessToken(fixture.user)
        val sessionId = createSession(fixture.note, token)
        val first = connect(sessionId, token, ALLOWED_ORIGIN)
        try {
            awaitType(first, "connected")

            val rejected = connect(sessionId, token, ALLOWED_ORIGIN)
            assertThat(rejected.closed.get(3, TimeUnit.SECONDS)).isNotEqualTo(CloseStatus.NORMAL)
            assertThat(rejected.messages).isEmpty()
        } finally {
            if (first.session.isOpen) first.session.close()
        }
    }

    @Test
    fun `정상 stop 없이 연결이 끊기면 CLIENT_DISCONNECTED로 중단한다`() {
        val fixture = saveFixture()
        val token = accessToken(fixture.user)
        val sessionId = createSession(fixture.note, token)
        val socket = connect(sessionId, token, ALLOWED_ORIGIN)
        awaitType(socket, "connected")

        socket.session.close()

        awaitStatus(sessionId, token, "INTERRUPTED", "CLIENT_DISCONNECTED")
    }

    @Test
    fun `완료한 노트는 새 세션을 생성해 전사를 다시 시작한다`() {
        val fixture = saveFixture()
        val token = accessToken(fixture.user)
        val firstId = createSession(fixture.note, token)
        val socket = connect(firstId, token, ALLOWED_ORIGIN)
        awaitType(socket, "connected")
        socket.session.sendMessage(TextMessage("""{"type":"stop"}"""))
        awaitType(socket, "completed")

        val secondId = createSession(fixture.note, token)

        assertThat(secondId).isNotEqualTo(firstId)
    }

    @Test
    fun `확정 전사 commit이 실패하면 final을 보내지 않고 세션을 중단한다`() {
        val fixture = saveFixture()
        val token = accessToken(fixture.user)
        val sessionId = createSession(fixture.note, token)
        every { persistFinalTranscriptHandler(any()) } throws DataIntegrityViolationException("commit 실패")
        val socket = connect(sessionId, token, ALLOWED_ORIGIN)
        try {
            awaitType(socket, "connected")
            socket.session.sendMessage(BinaryMessage(byteArrayOf(1)))
            socket.session.sendMessage(BinaryMessage(byteArrayOf(2)))

            val receivedTypes = receiveUntilError(socket)

            assertThat(receivedTypes).contains("partial", "error")
            assertThat(receivedTypes).doesNotContain("final")
            assertThat(segmentJpaRepository.count()).isZero()
            awaitStatus(sessionId, token, "INTERRUPTED", "INTERNAL_ERROR")
        } finally {
            if (socket.session.isOpen) socket.session.close()
            every { persistFinalTranscriptHandler(any()) } answers { callOriginal() }
        }
    }

    private data class Fixture(val user: User, val note: Note)

    private data class TestSocket(
        val session: WebSocketSession,
        val messages: BlockingQueue<String>,
        val closed: CompletableFuture<CloseStatus>,
    )

    private fun saveFixture(): Fixture {
        val workspace = workspaceJpaRepository.saveAndFlush(Workspace.create("제품팀"))
        val user = userJpaRepository.saveAndFlush(
            User("테스트", "${UUID.randomUUID()}@example.com", null, requireNotNull(workspace.id)),
        )
        memberJpaRepository.saveAndFlush(
            WorkspaceMember(requireNotNull(workspace.id), requireNotNull(user.id), WorkspaceMemberRole.MEMBER),
        )
        val project = projectJpaRepository.saveAndFlush(Project.create(requireNotNull(workspace.id), "출시"))
        val note = noteJpaRepository.saveAndFlush(Note.create(requireNotNull(project.id), "회의"))
        return Fixture(user, note)
    }

    private fun createSession(note: Note, token: String): String = given()
        .cookie(cookieName(), token)
        .body(
            mapOf(
                "audioFormat" to mapOf(
                    "mimeType" to "audio/webm;codecs=opus",
                    "sampleRate" to 48_000,
                    "channels" to 1,
                ),
            ),
        )
        .post("/v1/notes/${note.id}/transcription-sessions")
        .then().statusCode(201)
        .extract().path("data.sessionId")

    private fun connect(sessionId: String, token: String?, origin: String): TestSocket {
        val messages = LinkedBlockingQueue<String>()
        val closed = CompletableFuture<CloseStatus>()
        val headers = WebSocketHttpHeaders().apply {
            this.origin = origin
            if (token != null) add(HttpHeaders.COOKIE, "${cookieName()}=$token")
        }
        val handler = object : TextWebSocketHandler() {
            override fun handleTextMessage(session: WebSocketSession, message: TextMessage) {
                messages.add(message.payload)
            }

            override fun afterConnectionClosed(session: WebSocketSession, status: CloseStatus) {
                closed.complete(status)
            }
        }
        val session = client.execute(
            handler,
            headers,
            URI("ws://localhost:$port/ws/transcription-sessions/$sessionId"),
        ).get(3, TimeUnit.SECONDS)
        return TestSocket(session, messages, closed)
    }

    private fun awaitType(socket: TestSocket, type: String): JsonNode {
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(3)
        while (System.nanoTime() < deadline) {
            val payload = socket.messages.poll(100, TimeUnit.MILLISECONDS) ?: continue
            val message = objectMapper.readTree(payload)
            if (message["type"].asText() == type) return message
        }
        error("WebSocket $type event를 받지 못했습니다.")
    }

    private fun receiveUntilError(socket: TestSocket): List<String> {
        val types = mutableListOf<String>()
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(3)
        while (System.nanoTime() < deadline) {
            val payload = socket.messages.poll(100, TimeUnit.MILLISECONDS) ?: continue
            val type = objectMapper.readTree(payload)["type"].asText()
            types += type
            if (type == "error") return types
        }
        error("WebSocket error event를 받지 못했습니다.")
    }

    private fun awaitStatus(sessionId: String, token: String, status: String, endReason: String) {
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(3)
        while (System.nanoTime() < deadline) {
            val response = given().cookie(cookieName(), token)
                .get("/v1/transcription-sessions/$sessionId")
            if (response.path<String>("data.status") == status) {
                assertThat(response.path<String>("data.endReason")).isEqualTo(endReason)
                return
            }
            Thread.sleep(50)
        }
        error("전사 세션이 $status 상태가 되지 않았습니다.")
    }

    private fun accessToken(user: User): String = tokenProvider.issueAccessToken(requireNotNull(user.id))

    private fun cookieName(): String = authProperties.accessToken.cookie.name

    companion object {
        private const val ALLOWED_ORIGIN = "http://localhost:3000"
    }
}
