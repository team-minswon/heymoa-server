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
import com.heymoa.support.elevenlabs.MockElevenLabsRealtimeServer
import com.heymoa.transcription.infra.persistence.TranscriptSegmentJpaRepository
import com.heymoa.user.domain.User
import com.heymoa.user.infra.persistence.UserJpaRepository
import com.heymoa.workspace.domain.Workspace
import com.heymoa.workspace.domain.WorkspaceMember
import com.heymoa.workspace.domain.WorkspaceMemberRole
import com.heymoa.workspace.infra.persistence.WorkspaceJpaRepository
import com.heymoa.workspace.infra.persistence.WorkspaceMemberJpaRepository
import io.restassured.RestAssured.given
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.hamcrest.Matchers.equalTo
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import org.springframework.http.HttpHeaders
import org.springframework.http.MediaType
import org.springframework.messaging.converter.ByteArrayMessageConverter
import org.springframework.messaging.converter.CompositeMessageConverter
import org.springframework.messaging.converter.MappingJackson2MessageConverter
import org.springframework.messaging.simp.stomp.StompFrameHandler
import org.springframework.messaging.simp.stomp.StompHeaders
import org.springframework.messaging.simp.stomp.StompSession
import org.springframework.messaging.simp.stomp.StompSessionHandlerAdapter
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import org.springframework.web.socket.WebSocketHttpHeaders
import org.springframework.web.socket.client.standard.StandardWebSocketClient
import org.springframework.web.socket.messaging.WebSocketStompClient
import java.lang.reflect.Type
import java.util.UUID
import java.util.concurrent.BlockingQueue
import java.util.concurrent.CompletableFuture
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

class TranscriptionStompControllerE2eTest(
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
    private val client = WebSocketStompClient(StandardWebSocketClient()).apply {
        messageConverter = CompositeMessageConverter(
            listOf(
                ByteArrayMessageConverter(),
                MappingJackson2MessageConverter().apply {
                    objectMapper =
                        this@TranscriptionStompControllerE2eTest.objectMapper
                },
            ),
        )
    }

    @AfterEach
    fun resetElevenLabs() {
        mockElevenLabs.reset()
    }

    @Test
    fun `PCM을 commit하면 partial과 저장된 final을 받고 정상 완료한다`() {
        val fixture = saveFixture()
        val token = accessToken(fixture.user)
        val sessionId = createSession(fixture.note, token)
        mockElevenLabs.enqueueTranscript(listOf("오늘 ", "오늘 회의"), "오늘 회의")
        val socket = connect(sessionId, token, ALLOWED_ORIGIN)
        try {
            assertThat(awaitType(socket, "connected")["sessionId"].asText()).isEqualTo(sessionId)
            send(socket, sessionId, "audio", byteArrayOf(0, 0, 1, 0))
            send(socket, sessionId, "commit")

            assertThat(awaitType(socket, "partial")["text"].asText()).isEqualTo("오늘 ")
            assertThat(awaitType(socket, "partial")["text"].asText()).isEqualTo("오늘 회의")
            val final = awaitType(socket, "final")
            assertThat(segmentJpaRepository.existsById(final["segmentId"].asText())).isTrue()
            assertThat(final["startedAtMs"].asLong()).isZero()

            send(socket, sessionId, "stop")
            assertThat(awaitType(socket, "completed")["sessionId"].asText()).isEqualTo(sessionId)
            awaitStatus(sessionId, token, "COMPLETED", null)

            given().cookie(cookieName(), token)
                .get("/v1/notes/${fixture.note.id}/transcript")
                .then().statusCode(200)
                .body("data.segments[0].text", equalTo("오늘 회의"))

            assertThat(mockElevenLabs.receivedMessages().map { it["message_type"].asText() })
                .containsOnly("input_audio_chunk")
        } finally {
            disconnect(socket)
        }
    }

    @Test
    fun `인증 쿠키가 없으면 STOMP handshake를 거부한다`() {
        val fixture = saveFixture()
        val sessionId = createSession(fixture.note, accessToken(fixture.user))

        assertThatThrownBy { connect(sessionId, null, ALLOWED_ORIGIN) }
    }

    @Test
    fun `허용되지 않은 Origin은 STOMP handshake를 거부한다`() {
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
        try {
            assertThat(awaitType(rejected, "error")["code"].asText()).isEqualTo("STT_CONNECTION_FAILED")
        } finally {
            disconnect(rejected)
        }
    }

    @Test
    fun `같은 전사 세션의 두 번째 STOMP 연결만 거부한다`() {
        val fixture = saveFixture()
        val token = accessToken(fixture.user)
        val sessionId = createSession(fixture.note, token)
        val first = connect(sessionId, token, ALLOWED_ORIGIN)
        awaitType(first, "connected")
        val rejected = connect(sessionId, token, ALLOWED_ORIGIN)
        try {
            assertThat(awaitType(rejected, "error")["code"].asText()).isEqualTo("STT_CONNECTION_FAILED")
            assertThat(first.messages).isEmpty()
        } finally {
            disconnect(rejected)
            disconnect(first)
        }
        awaitStatus(sessionId, token, "INTERRUPTED", "CLIENT_DISCONNECTED")
    }

    @Test
    fun `잘못된 PCM body는 오류 event로 세션을 중단한다`() {
        listOf(byteArrayOf(0), byteArrayOf()).forEach { invalidAudio ->
            val fixture = saveFixture()
            val token = accessToken(fixture.user)
            val sessionId = createSession(fixture.note, token)
            val socket = connect(sessionId, token, ALLOWED_ORIGIN)
            try {
                awaitType(socket, "connected")
                send(socket, sessionId, "audio", invalidAudio)

                assertThat(awaitType(socket, "error")["code"].asText()).isEqualTo("INVALID_AUDIO_FRAME")
                awaitStatus(sessionId, token, "INTERRUPTED", "CLIENT_PROTOCOL_ERROR")
            } finally {
                disconnect(socket)
            }
        }
    }

    @Test
    fun `브라우저 disconnect는 저장된 final을 유지하고 세션을 중단한다`() {
        val fixture = saveFixture()
        val token = accessToken(fixture.user)
        val sessionId = createSession(fixture.note, token)
        mockElevenLabs.enqueueTranscript(listOf("저장된 "), "저장된 전사")
        val socket = connect(sessionId, token, ALLOWED_ORIGIN)
        awaitType(socket, "connected")
        send(socket, sessionId, "audio", byteArrayOf(0, 0))
        send(socket, sessionId, "commit")
        val final = awaitType(socket, "final")

        disconnect(socket)

        awaitStatus(sessionId, token, "INTERRUPTED", "CLIENT_DISCONNECTED")
        assertThat(segmentJpaRepository.existsById(final["segmentId"].asText())).isTrue()
    }

    @Test
    fun `ElevenLabs failure는 오류 event로 세션을 중단한다`() {
        val fixture = saveFixture()
        val token = accessToken(fixture.user)
        val sessionId = createSession(fixture.note, token)
        mockElevenLabs.enqueueFailure("transcriber_error", "upstream failed")
        val socket = connect(sessionId, token, ALLOWED_ORIGIN)
        try {
            awaitType(socket, "connected")
            send(socket, sessionId, "audio", byteArrayOf(0, 0))
            send(socket, sessionId, "commit")

            assertThat(awaitType(socket, "error")["code"].asText()).isEqualTo("STT_TRANSCRIPTION_FAILED")
            awaitStatus(sessionId, token, "INTERRUPTED", "STT_PROVIDER_ERROR")
        } finally {
            disconnect(socket)
        }
    }

    @Test
    fun `완료한 노트는 새 세션을 생성해 전사를 다시 시작한다`() {
        val fixture = saveFixture()
        val token = accessToken(fixture.user)
        val firstId = createSession(fixture.note, token)
        val socket = connect(firstId, token, ALLOWED_ORIGIN)
        awaitType(socket, "connected")
        send(socket, firstId, "stop")
        awaitType(socket, "completed")
        disconnect(socket)

        val secondId = createSession(fixture.note, token)

        assertThat(secondId).isNotEqualTo(firstId)
    }

    private data class Fixture(val user: User, val note: Note)

    private data class TestSocket(
        val session: StompSession,
        val messages: BlockingQueue<JsonNode>,
        val replyId: String,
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
        .post("/v1/notes/${note.id}/transcription-sessions")
        .then().statusCode(201)
        .extract().path("data.sessionId")

    private fun connect(sessionId: String, token: String?, origin: String): TestSocket {
        val messages = LinkedBlockingQueue<JsonNode>()
        val ready = CompletableFuture<TestSocket>()
        val headers = WebSocketHttpHeaders().apply {
            this.origin = origin
            if (token != null) add(HttpHeaders.COOKIE, "${cookieName()}=$token")
        }
        val handler = object : StompSessionHandlerAdapter() {
            override fun afterConnected(session: StompSession, connectedHeaders: StompHeaders) {
                val replyId = UUID.randomUUID().toString()
                val socket = TestSocket(session, messages, replyId)
                session.subscribe(
                    "/user/queue/transcription-sessions/$replyId/events",
                    object : StompFrameHandler {
                        override fun getPayloadType(headers: StompHeaders): Type = JsonNode::class.java

                        override fun handleFrame(headers: StompHeaders, payload: Any?) {
                            messages.add(payload as JsonNode)
                        }
                    },
                )
                send(socket, sessionId, "connect")
                ready.complete(socket)
            }

            override fun handleTransportError(session: StompSession, exception: Throwable) {
                ready.completeExceptionally(exception)
            }
        }
        client.connectAsync(
            "ws://localhost:$port/ws/transcriptions",
            headers,
            StompHeaders(),
            handler,
        ).get(3, TimeUnit.SECONDS)
        return ready.get(3, TimeUnit.SECONDS)
    }

    private fun send(socket: TestSocket, sessionId: String, action: String, payload: ByteArray = byteArrayOf()) {
        val headers = StompHeaders().apply {
            destination = "/app/transcription-sessions/$sessionId/$action"
            if (action == "audio") contentType = MediaType.APPLICATION_OCTET_STREAM
            if (action == "connect") set("reply-id", socket.replyId)
        }
        socket.session.send(headers, payload)
    }

    private fun disconnect(socket: TestSocket) {
        if (socket.session.isConnected) socket.session.disconnect()
    }

    private fun awaitType(socket: TestSocket, type: String): JsonNode {
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(3)
        while (System.nanoTime() < deadline) {
            val message = socket.messages.poll(100, TimeUnit.MILLISECONDS) ?: continue
            if (message["type"].asText() == type) return message
        }
        error("STOMP $type event를 받지 못했습니다.")
    }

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

    private fun accessToken(user: User): String = tokenProvider.issueAccessToken(requireNotNull(user.id))

    private fun cookieName(): String = authProperties.accessToken.cookie.name

    companion object {
        private const val ALLOWED_ORIGIN = "http://localhost:3000"
        private val mockElevenLabs = MockElevenLabsRealtimeServer().apply { start() }

        @JvmStatic
        @DynamicPropertySource
        fun elevenLabsProperties(registry: DynamicPropertyRegistry) {
            registry.add("transcription.elevenlabs.api-key") { "test-elevenlabs-key" }
            registry.add("transcription.elevenlabs.endpoint") { mockElevenLabs.endpoint().toString() }
        }

        @JvmStatic
        @AfterAll
        fun closeElevenLabs() {
            mockElevenLabs.close()
        }
    }
}
