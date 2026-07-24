package com.heymoa.agentchat.infra.ai

import com.heymoa.agentchat.application.exception.AgentChatStreamException
import com.heymoa.agentchat.infra.ai.dto.AgentChatMessageApiRequest
import com.heymoa.support.AbstractIntegrationTest
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.Test
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource

class AgentChatSseClientIT(private val client: AgentChatSseClient) : AbstractIntegrationTest() {
    private fun request() = AgentChatMessageApiRequest(
        message = "안녕",
        scope = "workspace",
        chatKind = "personal",
        workspaceId = "0HZX2K7M9Q4AB",
        noteId = null,
        requestedBy = "테스트",
        toolCredentials = emptyMap(),
    )

    @Test
    fun `SSE 이벤트를 순서대로 전달하고 message_end content를 반환한다`() {
        server.enqueue(
            sse(
                """
                event: message_start
                data: {"chatId":"0HZX2K7M9Q4AB","messageId":"m1"}

                event: token
                data: {"delta":"안"}

                event: token
                data: {"delta":"녕"}

                event: message_end
                data: {"messageId":"m1","content":"안녕하세요"}

                """.trimIndent(),
            ),
        )
        val events = mutableListOf<Pair<String, String>>()

        val content = client.stream("0HZX2K7M9Q4AB", request()) { name, data -> events.add(name to data) }

        assertThat(events.map { it.first }).containsExactly("message_start", "token", "token", "message_end")
        assertThat(events[1].second).contains("\"delta\":\"안\"")
        assertThat(content).isEqualTo("안녕하세요")
    }

    @Test
    fun `error 이벤트로 끝나면 null을 반환한다`() {
        server.enqueue(
            sse(
                """
                event: token
                data: {"delta":"부분"}

                event: error
                data: {"code":"LLM_PROVIDER_ERROR","message":"장애"}

                """.trimIndent(),
            ),
        )
        val events = mutableListOf<String>()

        val content = client.stream("0HZX2K7M9Q4AB", request()) { name, _ -> events.add(name) }

        assertThat(events).containsExactly("token", "error")
        assertThat(content).isNull()
    }

    @Test
    fun `upstream이 SSE 대신 오류를 반환하면 예외를 던진다`() {
        server.enqueue(MockResponse().setResponseCode(500).setBody("""{"error":"internal"}"""))

        assertThatThrownBy { client.stream("0HZX2K7M9Q4AB", request()) { _, _ -> } }
            .isInstanceOf(AgentChatStreamException::class.java)
    }

    @Test
    fun `message_end에 content가 없으면 예외를 던진다`() {
        server.enqueue(
            sse(
                """
                event: message_end
                data: {"messageId":"m1"}

                """.trimIndent(),
            ),
        )

        assertThatThrownBy { client.stream("0HZX2K7M9Q4AB", request()) { _, _ -> } }
            .isInstanceOf(AgentChatStreamException::class.java)
    }

    @Test
    fun `message_end content가 문자열이 아니면 예외를 던진다`() {
        server.enqueue(
            sse(
                """
                event: message_end
                data: {"messageId":"m1","content":123}

                """.trimIndent(),
            ),
        )

        assertThatThrownBy { client.stream("0HZX2K7M9Q4AB", request()) { _, _ -> } }
            .isInstanceOf(AgentChatStreamException::class.java)
    }

    @Test
    fun `종료 이벤트 없이 스트림이 끝나면 예외를 던진다`() {
        server.enqueue(
            sse(
                """
                event: token
                data: {"delta":"부분만"}

                """.trimIndent(),
            ),
        )

        assertThatThrownBy { client.stream("0HZX2K7M9Q4AB", request()) { _, _ -> } }
            .isInstanceOf(AgentChatStreamException::class.java)
    }

    private fun sse(body: String): MockResponse =
        MockResponse().setHeader("Content-Type", "text/event-stream").setBody(body)

    companion object {
        private val server = MockWebServer().apply { start() }

        @JvmStatic
        @DynamicPropertySource
        fun aiEndpoint(registry: DynamicPropertyRegistry) {
            registry.add("analysis.ai.base-url") { server.url("/").toString() }
        }

        @JvmStatic
        @AfterAll
        fun shutdown() {
            server.shutdown()
        }
    }
}
