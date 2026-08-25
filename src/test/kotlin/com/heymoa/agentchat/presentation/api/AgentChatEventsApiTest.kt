package com.heymoa.agentchat.presentation.api

import com.heymoa.agentchat.application.AgentChatEventPublishHandler
import com.heymoa.agentchat.domain.AgentChat
import com.heymoa.agentchat.infra.persistence.AgentChatJpaRepository
import com.heymoa.support.AbstractApiTest
import com.heymoa.support.fixture.Fixtures
import com.heymoa.support.fixture.MemberWithNote
import io.restassured.RestAssured.given
import org.assertj.core.api.Assertions.assertThat
import org.hamcrest.Matchers.equalTo
import org.junit.jupiter.api.Test
import org.springframework.http.HttpStatus

/**
 * `GET /events` 는 **검증 → 구독 → 재생이 한 요청 안에 다 들어가는 유일한 경로**다.
 * 층을 갈라 보면 각각은 맞는데 합쳐서 틀리는 실패가 남는다.
 *
 * 여기서는 **닫히는 경우만** 본다 — 도는 턴이 있으면 스트림이 절대 상한까지 열려 있어
 * 본문을 끝까지 읽을 수 없고, 그 경우는 `SubscribeAgentChatEventsServiceIT` 가 본다.
 */
class AgentChatEventsApiTest(
    private val agentChatJpaRepository: AgentChatJpaRepository,
    private val eventPublishHandler: AgentChatEventPublishHandler,
    private val fixtures: Fixtures,
) : AbstractApiTest() {
    private fun settledChat(): Pair<MemberWithNote, String> {
        val f = fixtures.memberWithNote()
        val chatId = requireNotNull(
            agentChatJpaRepository.saveAndFlush(AgentChat.create(f.userId, f.workspaceId, null)).id,
        )
        // 도는 턴이 없다 — 밀린 것만 주고 닫힌다.
        eventPublishHandler.publish(chatId, "token", """{"delta":"안"}""")
        eventPublishHandler.publish(chatId, "message_end", """{"messageId":"m1"}""")
        return f to chatId
    }

    /** **히스토리가 준 값을 그대로 `?after=` 에 넣는다** — 둘이 같은 좌표계다. */
    @Test
    fun `커서 다음부터 재생하고 도는 턴이 없으면 닫는다`() {
        val (f, chatId) = settledChat()

        val body = given().cookie(cookieName(), accessToken(f.user))
            .accept("text/event-stream")
            .get("/v1/agent-chats/{chatId}/events?after=1", chatId)
            .then().statusCode(HttpStatus.OK.value())
            .extract().body().asString()

        assertThat(body).contains("id:2")
        assertThat(body).contains("event:message_end")
        assertThat(body).doesNotContain("id:1")
    }

    @Test
    fun `커서가 없으면 로그에 남은 것을 처음부터 준다`() {
        val (f, chatId) = settledChat()

        val body = given().cookie(cookieName(), accessToken(f.user))
            .accept("text/event-stream")
            .get("/v1/agent-chats/{chatId}/events", chatId)
            .then().statusCode(HttpStatus.OK.value())
            .extract().body().asString()

        assertThat(body).contains("id:1")
        assertThat(body).contains("id:2")
    }

    /**
     * **소비자가 없는 입력을 남기면 우선순위 규칙만 거짓말로 남는다.** 화면이 `fetch` 로 직접
     * 파싱해서 이 헤더를 안 보내므로 **읽지 않는다** — 보내도 `after` 만 듣는다.
     */
    @Test
    fun `Last-Event-ID 헤더를 보내도 아무 일이 안 일어난다`() {
        val (f, chatId) = settledChat()

        val body = given().cookie(cookieName(), accessToken(f.user))
            .accept("text/event-stream")
            .header("Last-Event-ID", "2")
            .get("/v1/agent-chats/{chatId}/events?after=1", chatId)
            .then().statusCode(HttpStatus.OK.value())
            .extract().body().asString()

        // 헤더가 읽혔다면 2 뒤부터라 본문이 비었을 것이다.
        assertThat(body).contains("id:2")
    }

    /** 헤더를 쓴 뒤에는 상태 코드를 못 낸다 — 남의 대화도 반쯤 열린 SSE 로 답하게 된다. */
    @Test
    fun `남의 대화면 스트림을 열기 전에 404 다`() {
        val (_, chatId) = settledChat()
        val outsider = fixtures.memberWithNote()

        given().cookie(cookieName(), accessToken(outsider.user))
            .accept("text/event-stream, application/json")
            .get("/v1/agent-chats/{chatId}/events", chatId)
            .then().statusCode(HttpStatus.NOT_FOUND.value())
            .body("error.code", equalTo("AGENT_CHAT_NOT_FOUND"))
    }

    @Test
    fun `커서가 음수면 400 이다`() {
        val (f, chatId) = settledChat()

        given().cookie(cookieName(), accessToken(f.user))
            .accept("text/event-stream, application/json")
            .get("/v1/agent-chats/{chatId}/events?after=-1", chatId)
            .then().statusCode(HttpStatus.BAD_REQUEST.value())
    }
}
