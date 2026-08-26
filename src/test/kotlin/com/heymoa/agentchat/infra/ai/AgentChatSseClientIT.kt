package com.heymoa.agentchat.infra.ai

import com.heymoa.agentchat.application.exception.AgentChatStreamException
import com.heymoa.agentchat.infra.ai.dto.AgentChatMessageApiRequest
import com.heymoa.agentchat.infra.ai.dto.ResumeApprovalApiRequest
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.mockserver.MockServers
import okhttp3.mockwebserver.MockResponse
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test

class AgentChatSseClientIT(private val client: AgentChatSseClient) : AbstractIntegrationTest() {
    private val server get() = MockServers.ai

    private fun request() = AgentChatMessageApiRequest(
        message = "안녕",
        workspaceId = "0HZX2K7M9Q4AB",
        noteIds = emptyList(),
        projectIds = emptyList(),
        requestedBy = "테스트",
        turnId = "0K9TURN00001Z",
        // 빈 맵이면 필드가 통째로 빠져도 본문이 그럴듯해 보인다. 값을 실어야 유실이 드러난다.
        toolCredentials = mapOf("LINEAR" to "lin-at-1"),
    )

    /**
     * 응답만 enqueue하고 넘어가면 **요청 본문이 통째로 비어도 초록**이다 (APP-217). 도착한 요청을
     * 열어 계약 필드가 실제로 실렸는지 본다 — 특히 `toolCredentials`는 빠져도 SSE 파싱이 멀쩡하다.
     */
    private fun assertSentRequest() {
        val recorded = server.takeRequest()
        assertThat(recorded.method).isEqualTo("POST")
        assertThat(recorded.path).isEqualTo("/internal/v1/agent-chats/0HZX2K7M9Q4AB/messages")
        assertThat(recorded.getHeader("Content-Type")).contains("application/json")
        assertThat(recorded.body.readUtf8())
            .contains("\"message\":\"안녕\"")
            .contains("\"noteIds\":[]")
            .contains("\"projectIds\":[]")
            .contains("\"workspaceId\":\"0HZX2K7M9Q4AB\"")
            .contains("\"requestedBy\":\"테스트\"")
            // **로그를 잇는 유일한 열쇠다.** 빠져도 SSE 파싱은 멀쩡해서, 사고가 난 뒤에야
            // 두 레포의 로그가 서로를 못 찾는 것으로 드러난다 (APP-482).
            .contains("\"turnId\":\"0K9TURN00001Z\"")
            .contains("\"toolCredentials\":{\"LINEAR\":\"lin-at-1\"}")
    }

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
        assertSentRequest()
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
        assertSentRequest()
    }

    @Test
    fun `upstream이 SSE 대신 오류를 반환하면 예외를 던진다`() {
        server.enqueue(MockResponse().setResponseCode(500).setBody("""{"error":"internal"}"""))

        assertThatThrownBy { client.stream("0HZX2K7M9Q4AB", request()) { _, _ -> } }
            .isInstanceOf(AgentChatStreamException::class.java)
        assertSentRequest()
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
        assertSentRequest()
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
        assertSentRequest()
    }

    /**
     * ★ **공백뿐인 content 는 「있는 것」이 아니다.**
     *
     * 답변 행의 불변식이 `require(content.isNotBlank())` 인데 여기가 `isNotEmpty` 였다.
     * 그래서 `"   "` 가 클라이언트를 통과한 뒤 **저장에서 던졌고**, 그때는 이미 릴레이가
     * 턴을 `COMPLETED` 로 굳힌 뒤라 `settleIfLive` 가 0행이었다 —
     * **종료 프레임이 영영 안 나가고** 붙어 있는 스트림이 30분을 매달렸다.
     *
     * 여기서 걸러야 정상 실패 경로(`turn_failed`)를 탄다. 화면은 「실패」를 본다.
     */
    @Test
    fun `message_end content가 공백뿐이면 예외를 던진다`() {
        server.enqueue(
            sse(
                """
                event: message_end
                data: {"messageId":"m1","content":"   "}

                """.trimIndent(),
            ),
        )

        assertThatThrownBy { client.stream("0HZX2K7M9Q4AB", request()) { _, _ -> } }
            .isInstanceOf(AgentChatStreamException::class.java)
        assertSentRequest()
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
        assertSentRequest()
    }

    private fun sse(body: String): MockResponse =
        MockResponse().setHeader("Content-Type", "text/event-stream").setBody(body)

    /**
     * ⚠️ **ai 계약을 앞질러 간다.** APP-482 가 이 모양을 낼 때까지 실제로는 안 도는 경로이고,
     * 여기 적힌 것이 **server 가 기대하는 계약**이다. ai 가 서면 이 검사가 회귀 방어가 된다.
     *
     * 재개도 **스트림**이다 — 예전에는 204 만 받았고 재개 프레임은 1차 스트림으로 왔는데,
     * 그러면 승인 대기 동안 그 연결이 살아 있어야 한다. **사람을 기다리는 시간은 연결이
     * 버티는 시간보다 길다** (APP-487).
     */
    @Test
    fun `재개는 SSE 를 돌려주고 프레임이 그대로 흐른다`() {
        server.enqueue(
            MockResponse()
                .setHeader("Content-Type", "text/event-stream")
                .setBody(
                    "event: token\ndata: {\"delta\":\"안\"}\n\n" +
                        "event: message_end\ndata: {\"messageId\":\"m1\",\"content\":\"안녕하세요\"}\n\n",
                ),
        )
        val received = mutableListOf<String>()

        val content = client.resume(
            "0HZX2K7M9Q4AB",
            "0K9GVJT2C4Q1Z",
            resumeRequest("APPROVED", mapOf("LINEAR" to "lin-at-1")),
        ) { name, _ -> received += name }

        assertThat(received).containsExactly("token", "message_end")
        assertThat(content).isEqualTo("안녕하세요")

        // 응답만 enqueue 하고 넘어가면 **본문이 통째로 비어도 초록**이다 (APP-217).
        val recorded = server.takeRequest()
        assertThat(recorded.method).isEqualTo("POST")
        assertThat(recorded.path)
            .isEqualTo("/internal/v1/agent-chats/0HZX2K7M9Q4AB/approvals/0K9GVJT2C4Q1Z/resolve")
        assertThat(recorded.getHeader("Upgrade")).isNull()
        assertThat(recorded.body.readUtf8())
            .contains("\"decision\":\"APPROVED\"")
            // 재개도 같은 턴이다 — 1차 스트림과 같은 값이 실려야 로그가 한 줄로 이어진다.
            .contains("\"turnId\":\"0K9TURN00001Z\"")
            // **토큰을 그 자리에서 다시 꺼낸다** — 턴을 열 때 꺼낸 것은 이미 죽어 있을 수 있다.
            .contains("\"toolCredentials\":{\"LINEAR\":\"lin-at-1\"}")
    }

    /**
     * **메시지 요청이 받는 것을 전부 다시 받는다** — ai 가 1차에서 붙들어 둔 것이 하나도 없다.
     * 다만 그 값들은 **브라우저가 보낸 것이 아니라** server 가 그 턴의 `USER` 행에서 다시 읽은
     * 것이다.
     */
    @Test
    fun `재개 본문이 범위와 요청자를 다시 싣는다`() {
        server.enqueue(
            MockResponse()
                .setHeader("Content-Type", "text/event-stream")
                .setBody("event: message_end\ndata: {\"messageId\":\"m1\",\"content\":\"끝\"}\n\n"),
        )

        client.resume("0HZX2K7M9Q4AB", "0K9GVJT2C4Q1Z", resumeRequest("REJECTED", emptyMap())) { _, _ -> }

        assertThat(server.takeRequest().body.readUtf8())
            .contains("\"decision\":\"REJECTED\"")
            .contains("\"message\":\"안녕\"")
            .contains("\"workspaceId\":\"0HZX2K7M9Q4AB\"")
            .contains("\"requestedBy\":\"테스트\"")
            .contains("\"turnId\":\"0K9TURN00001Z\"")
    }

    private fun resumeRequest(decision: String, credentials: Map<String, String>) = ResumeApprovalApiRequest(
        decision = decision,
        message = "안녕",
        workspaceId = "0HZX2K7M9Q4AB",
        noteIds = emptyList(),
        projectIds = emptyList(),
        requestedBy = "테스트",
        turnId = "0K9TURN00001Z",
        toolCredentials = credentials,
    )
}
