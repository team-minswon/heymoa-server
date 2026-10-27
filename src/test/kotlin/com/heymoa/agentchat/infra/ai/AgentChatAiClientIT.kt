package com.heymoa.agentchat.infra.ai

import com.heymoa.agentchat.application.dto.AgentChatMessageApiRequest
import com.heymoa.agentchat.application.dto.ResumeApprovalApiRequest
import com.heymoa.agentchat.application.exception.AgentChatAiBusyException
import com.heymoa.agentchat.application.exception.AgentChatDispatchException
import com.heymoa.agentchat.application.exception.AgentChatUpstreamRejectedException
import com.heymoa.agentchat.domain.TurnFailureCode
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.mockserver.MockServers
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.SocketPolicy
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test

/** `202` 만 보는 클라이언트. 프레임은 응답이 아니라 스트림으로 온다. */
class AgentChatAiClientIT(private val client: AgentChatAiClient) : AbstractIntegrationTest() {
    private val server get() = MockServers.ai

    private fun request() = AgentChatMessageApiRequest(
        message = "안녕",
        workspaceId = "0HZX2K7M9Q4AB",
        noteIds = emptyList(),
        projectIds = emptyList(),
        requestedBy = "테스트",
        requestedByUserId = "0K9USER00001Z",
        turnId = "0K9TURN00001Z",
        toolCredentials = mapOf("linear" to "lin-at-1"),
    )

    private fun resumeRequest() = ResumeApprovalApiRequest(
        decision = "APPROVED",
        message = "안녕",
        workspaceId = "0HZX2K7M9Q4AB",
        noteIds = emptyList(),
        projectIds = emptyList(),
        requestedBy = "테스트",
        requestedByUserId = "0K9USER00001Z",
        turnId = "0K9TURN00001Z",
        toolCredentials = emptyMap(),
    )

    @Test
    fun `채팅 시작과 승인 재개는 영어를 본문으로 보내고 미설정이면 필드를 생략합니다`() {
        for (language in listOf("en", null)) {
            server.enqueue(MockResponse().setResponseCode(202))
            client.start("0HZX2K7M9Q4AB", request().copy(language = language))
            val start = tools.jackson.module.kotlin.jacksonMapperBuilder().build()
                .readTree(server.takeRequest().body.readUtf8())
            server.enqueue(MockResponse().setResponseCode(202))
            client.resume("0HZX2K7M9Q4AB", "0K9GVJT2C4Q1Z", resumeRequest().copy(language = language))
            val resumed = tools.jackson.module.kotlin.jacksonMapperBuilder().build()
                .readTree(server.takeRequest().body.readUtf8())
            for (body in listOf(start, resumed)) {
                if (language == null) {
                    assertThat(body.has("language")).isFalse()
                } else {
                    assertThat(body["language"].stringValue()).isEqualTo(language)
                }
            }
        }
    }

    private fun failureCodeOf(block: () -> Unit): TurnFailureCode =
        runCatching(block).exceptionOrNull().let { (it as AgentChatDispatchException).failureCode }

    /** 응답만 enqueue 하고 넘어가면 본문이 통째로 비어도 초록이다. 도착한 요청을 연다. */
    @Test
    fun `202 를 받으면 조용히 돌아오고 본문에 계약 필드가 실린다`() {
        server.enqueue(MockResponse().setResponseCode(202))

        client.start("0HZX2K7M9Q4AB", request())

        val recorded = server.takeRequest()
        assertThat(recorded.method).isEqualTo("POST")
        assertThat(recorded.path).isEqualTo("/internal/v1/agent-chats/0HZX2K7M9Q4AB/messages")
        assertThat(recorded.getHeader("Content-Type")).contains("application/json")
        // h2c 업그레이드를 시도하면 이 헤더가 붙고 본문이 빠진다 (APP-217).
        assertThat(recorded.getHeader("Upgrade")).isNull()
        assertThat(recorded.body.readUtf8())
            .contains("\"message\":\"안녕\"")
            .contains("\"turnId\":\"0K9TURN00001Z\"")
            // 표시 이름과 멤버 확인용 식별자는 다른 값이고 둘 다 실려야 한다 (APP-568).
            .contains("\"requestedBy\":\"테스트\"")
            .contains("\"requestedByUserId\":\"0K9USER00001Z\"")
            .contains("\"toolCredentials\":{\"linear\":\"lin-at-1\"}")
    }

    @Test
    fun `202 의 optional 생존 지원 token 을 시작과 재개마다 읽고 구 AI 는 null 로 둔다`() {
        val tokens = listOf("17c8a692-5d24-4a1d-a893-934889623e68", "4eaa9020-4f62-4b1c-a5c9-fb83bdb72459")
        for ((index, token) in tokens.withIndex()) {
            server.enqueue(
                MockResponse().setResponseCode(202).setHeader("Content-Type", "application/json")
                    .setBody("""{"heartbeatSupported":true,"heartbeatToken":"$token"}"""),
            )
            val accepted = if (index == 0) {
                client.start("0HZX2K7M9Q4AB", request())
            } else {
                client.resume("0HZX2K7M9Q4AB", "0K9GVJT2C4Q1Z", resumeRequest())
            }
            assertThat(accepted).isEqualTo(token)
            server.takeRequest()
        }
        for (body in listOf(
            "",
            "{}",
            """{"heartbeatSupported":false,"heartbeatToken":"${tokens[0]}"}""",
            """{"heartbeatSupported":true}""",
            """{"heartbeatSupported":true,"heartbeatToken":"invalid"}""",
        )) {
            server.enqueue(
                MockResponse().setResponseCode(202).setHeader("Content-Type", "application/json").setBody(body),
            )
            assertThat(client.start("0HZX2K7M9Q4AB", request())).isNull()
            server.takeRequest()
        }
    }

    /** 기본값(10초)과 다른 값이라야 헤더를 읽었는지 가려진다. */
    @Test
    fun `429 CAPACITY 는 바쁨이고 다시 시도 시각을 싣는다`() {
        server.enqueue(
            MockResponse().setResponseCode(429).setHeader("Retry-After", "7")
                .setHeader("Content-Type", "application/json")
                .setBody("""{"code":"CAPACITY","message":"동시 턴 자리가 다 찼습니다"}"""),
        )

        val busy = runCatching { client.start("0HZX2K7M9Q4AB", request()) }.exceptionOrNull()

        assertThat(busy).isInstanceOf(AgentChatAiBusyException::class.java)
        assertThat((busy as AgentChatAiBusyException).retryAfterSeconds).isEqualTo(7)
    }

    @Test
    fun `CAPACITY 가 아닌 429 는 바쁨이 아니라 재시도 불가 거절이다`() {
        server.enqueue(
            MockResponse().setResponseCode(429).setHeader("Content-Type", "application/json")
                .setBody("""{"code":"RATE_LIMITED","message":"너무 많이 불렀습니다"}"""),
        )

        assertThat(failureCodeOf { client.start("0HZX2K7M9Q4AB", request()) })
            .isEqualTo(TurnFailureCode.UPSTREAM_REJECTED)
    }

    /** ai 는 내려가는 중이면 턴을 시작하기 전에 거절한다. 같은 `turnId` 로 다른 태스크에 다시 보내도 두 벌이 안 된다. */
    @Test
    fun `503 DRAINING 도 받기 전 거절이라 바쁨이다`() {
        server.enqueue(
            MockResponse().setResponseCode(503).setHeader("Content-Type", "application/json")
                .setBody("""{"code":"DRAINING","message":"종료 중"}"""),
        )

        val busy = runCatching { client.start("0HZX2K7M9Q4AB", request()) }.exceptionOrNull()

        assertThat(busy).isInstanceOf(AgentChatAiBusyException::class.java)
    }

    @Test
    fun `4xx 는 UPSTREAM_REJECTED 다`() {
        server.enqueue(MockResponse().setResponseCode(400))

        assertThat(
            failureCodeOf {
                client.start("0HZX2K7M9Q4AB", request())
            },
        ).isEqualTo(TurnFailureCode.UPSTREAM_REJECTED)
    }

    @Test
    fun `5xx 는 UPSTREAM_ERROR 다`() {
        server.enqueue(MockResponse().setResponseCode(503))

        assertThat(failureCodeOf { client.start("0HZX2K7M9Q4AB", request()) }).isEqualTo(TurnFailureCode.UPSTREAM_ERROR)
    }

    @Test
    fun `연결이 끊기면 UPSTREAM_ERROR 다`() {
        // 요청을 읽고 끊는다. keep-alive 로 재사용된 연결은 DISCONNECT_AT_START 를 안 탄다.
        // JDK 클라이언트가 POST 를 한 번 재시도하므로 둘을 넣는다.
        repeat(2) { server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AFTER_REQUEST)) }

        assertThat(failureCodeOf { client.start("0HZX2K7M9Q4AB", request()) }).isEqualTo(TurnFailureCode.UPSTREAM_ERROR)
    }

    @Test
    fun `재개는 승인 경로로 가고 202 면 돌아온다`() {
        server.enqueue(MockResponse().setResponseCode(202))

        client.resume("0HZX2K7M9Q4AB", "0K9GVJT2C4Q1Z", resumeRequest())

        val recorded = server.takeRequest()
        assertThat(recorded.path).isEqualTo("/internal/v1/agent-chats/0HZX2K7M9Q4AB/approvals/0K9GVJT2C4Q1Z/resolve")
        assertThat(
            recorded.body.readUtf8(),
        ).contains("\"decision\":\"APPROVED\"").contains("\"turnId\":\"0K9TURN00001Z\"")
    }

    /** 「멈춰 선 자리가 이 승인이 아니다」. 호출부가 claim 을 되돌리고 404 로 답한다. */
    @Test
    fun `재개에 404 면 거절 예외다`() {
        server.enqueue(MockResponse().setResponseCode(404))

        assertThatThrownBy { client.resume("0HZX2K7M9Q4AB", "0K9GVJT2C4Q1Z", resumeRequest()) }
            .isInstanceOf(AgentChatUpstreamRejectedException::class.java)
    }

    @Test
    fun `재개에 그 밖의 4xx 는 UPSTREAM_REJECTED 다`() {
        server.enqueue(MockResponse().setResponseCode(422))

        assertThat(failureCodeOf { client.resume("0HZX2K7M9Q4AB", "0K9GVJT2C4Q1Z", resumeRequest()) })
            .isEqualTo(TurnFailureCode.UPSTREAM_REJECTED)
    }
}
