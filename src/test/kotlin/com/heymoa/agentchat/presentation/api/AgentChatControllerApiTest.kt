package com.heymoa.agentchat.presentation.api

import com.heymoa.agentchat.application.AgentChatTurnRepository
import com.heymoa.agentchat.application.StartAgentChatTurnHandler
import com.heymoa.agentchat.domain.AgentChatMessageRole
import com.heymoa.agentchat.domain.AgentChatTurnStatus
import com.heymoa.agentchat.domain.ToolApproval
import com.heymoa.agentchat.domain.ToolApprovalStatus
import com.heymoa.agentchat.domain.TurnFailureCode
import com.heymoa.agentchat.infra.persistence.AgentChatMessageJpaRepository
import com.heymoa.agentchat.infra.persistence.ToolApprovalJpaRepository
import com.heymoa.integration.domain.ToolConnection
import com.heymoa.integration.infra.TokenEncryptor
import com.heymoa.integration.infra.persistence.ToolConnectionEntity
import com.heymoa.integration.infra.persistence.ToolConnectionJpaRepository
import com.heymoa.shared.domain.ToolProvider
import com.heymoa.support.AbstractApiTest
import com.heymoa.support.concurrent.runConcurrently
import com.heymoa.support.fixture.AgentChatFrames
import com.heymoa.support.fixture.Fixtures
import com.heymoa.support.fixture.MemberWithNote
import com.heymoa.support.fixture.TurnStreams
import com.heymoa.support.mockserver.MockServers
import io.restassured.RestAssured.given
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.SocketPolicy
import org.assertj.core.api.Assertions.assertThat
import org.hamcrest.Matchers.equalTo
import org.hamcrest.Matchers.hasItem
import org.hamcrest.Matchers.nullValue
import org.junit.jupiter.api.Test
import org.springframework.data.repository.findByIdOrNull
import org.springframework.http.HttpStatus
import java.time.Instant
import java.util.concurrent.Callable
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/** 명령 셋 — 질문·승인·중지 — 과 히스토리. 프레임을 나르는 SSE 는 `AgentChatTurnEventsControllerApiTest` 가 본다. */
class AgentChatControllerApiTest(
    private val messageJpaRepository: AgentChatMessageJpaRepository,
    private val toolApprovalJpaRepository: ToolApprovalJpaRepository,
    private val toolConnectionJpaRepository: ToolConnectionJpaRepository,
    private val tokenEncryptor: TokenEncryptor,
    private val turnRepository: AgentChatTurnRepository,
    private val startHandler: StartAgentChatTurnHandler,
    private val streams: TurnStreams,
    private val fixtures: Fixtures,
) : AbstractApiTest() {
    private val ai get() = MockServers.ai

    private fun chat(f: MemberWithNote): String = requireNotNull(fixtures.agentChat(f.userId, f.workspaceId).id)

    private fun turn(f: MemberWithNote, chatId: String): String =
        startHandler.start(f.userId, chatId, "질문", emptyList())

    private fun row(turnId: String) = requireNotNull(turnRepository.findById(turnId))

    private fun contents(chatId: String, role: AgentChatMessageRole) =
        messageJpaRepository.findAll().filter { it.chatId == chatId && it.role == role }.map { it.content }

    private fun accepted() = MockResponse().setResponseCode(202)

    private fun sendMessage(f: MemberWithNote, chatId: String, noteIds: List<String> = emptyList()) =
        given().cookie(cookieName(), accessToken(f.user))
            .body(mapOf("message" to "안녕", "noteIds" to noteIds))
            .post("/v1/agent-chats/{chatId}/messages", chatId)
            .then()

    private fun waitingApproval(f: MemberWithNote, chatId: String): String {
        val turnId = turn(f, chatId)
        toolApprovalJpaRepository.saveAndFlush(
            ToolApproval.create(APPROVAL_ID, chatId, turnId, f.userId, "linear.create_issue", "이슈 생성", null),
        )
        turnRepository.settle(turnId, AgentChatTurnStatus.WAITING_APPROVAL, null, Instant.now())
        return turnId
    }

    private fun resolve(f: MemberWithNote, chatId: String) = given().cookie(cookieName(), accessToken(f.user))
        .body(mapOf("decision" to "APPROVED"))
        .post("/v1/agent-chats/{chatId}/approvals/{approvalId}/resolve", chatId, APPROVAL_ID)
        .then()

    private fun cancel(f: MemberWithNote, chatId: String, turnId: String) =
        given().cookie(cookieName(), accessToken(f.user))
            .post("/v1/agent-chats/{chatId}/turns/{turnId}/cancel", chatId, turnId)
            .then()

    private fun history(f: MemberWithNote, chatId: String) = given().cookie(cookieName(), accessToken(f.user))
        .get("/v1/agent-chats/{chatId}/messages", chatId)
        .then()

    /** 1 */
    @Test
    fun `질문하면 202 로 turnId 를 주고 턴 행과 질문 행이 서며 ai 에 turnId·크리덴셜·범위가 실린다`() {
        val f = fixtures.memberWithNote()
        toolConnectionJpaRepository.saveAndFlush(
            ToolConnectionEntity.from(
                ToolConnection.create(
                    f.workspaceId,
                    ToolProvider.LINEAR,
                    f.userId,
                    tokenEncryptor.encrypt("linear-access-token"),
                    null,
                    Instant.now().plusSeconds(3600),
                    "read",
                ),
            ),
        )
        val chatId = chat(f)
        ai.enqueue(accepted())

        val turnId: String = sendMessage(f, chatId, noteIds = listOf(f.noteId))
            .statusCode(HttpStatus.ACCEPTED.value())
            .body("success", equalTo(true))
            .extract()
            .path("data.turnId")

        assertThat(row(turnId).status).isEqualTo(AgentChatTurnStatus.IN_PROGRESS)
        assertThat(contents(chatId, AgentChatMessageRole.USER)).containsExactly("안녕")
        val recorded = requireNotNull(ai.takeRequest(5, TimeUnit.SECONDS))
        assertThat(recorded.path).isEqualTo("/internal/v1/agent-chats/$chatId/messages")
        assertThat(recorded.body.readUtf8())
            .contains("\"turnId\":\"$turnId\"")
            .contains("\"toolCredentials\":{\"linear\":\"linear-access-token\"}")
            .contains("\"noteIds\":[\"${f.noteId}\"]")
    }

    /** 2 */
    @Test
    fun `ai 가 500 이면 202 이고 턴은 UPSTREAM_ERROR 로 굳으며 스트림에 turn_failed 가 있다`() {
        val f = fixtures.memberWithNote()
        val chatId = chat(f)
        ai.enqueue(MockResponse().setResponseCode(500))

        val turnId: String = sendMessage(
            f,
            chatId,
        ).statusCode(HttpStatus.ACCEPTED.value()).extract().path("data.turnId")

        assertThat(row(turnId).status).isEqualTo(AgentChatTurnStatus.FAILED)
        assertThat(row(turnId).failureCode).isEqualTo(TurnFailureCode.UPSTREAM_ERROR)
        assertThat(streams.last(turnId)?.name).isEqualTo("turn_failed")
    }

    /** 3 */
    @Test
    fun `ai 가 400 이면 UPSTREAM_REJECTED 로 굳는다`() {
        val f = fixtures.memberWithNote()
        val chatId = chat(f)
        ai.enqueue(MockResponse().setResponseCode(400))

        val turnId: String = sendMessage(
            f,
            chatId,
        ).statusCode(HttpStatus.ACCEPTED.value()).extract().path("data.turnId")

        assertThat(row(turnId).failureCode).isEqualTo(TurnFailureCode.UPSTREAM_REJECTED)
        assertThat(streams.last(turnId)?.data).contains("UPSTREAM_REJECTED")
    }

    /** 4 */
    @Test
    fun `ai 연결이 끊기면 UPSTREAM_ERROR 로 굳는다`() {
        val f = fixtures.memberWithNote()
        val chatId = chat(f)
        // 요청을 읽고 끊는다. keep-alive 로 재사용된 연결은 DISCONNECT_AT_START 를 안 탄다.
        // JDK 클라이언트가 POST 를 한 번 재시도하므로 둘을 넣는다.
        repeat(2) { ai.enqueue(MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AFTER_REQUEST)) }

        val turnId: String = sendMessage(
            f,
            chatId,
        ).statusCode(HttpStatus.ACCEPTED.value()).extract().path("data.turnId")

        assertThat(row(turnId).failureCode).isEqualTo(TurnFailureCode.UPSTREAM_ERROR)
    }

    /** 5 */
    @Test
    fun `도는 턴이 있으면 409 와 activeTurnId 이고 ai 를 안 부른다`() {
        val f = fixtures.memberWithNote()
        val chatId = chat(f)
        val running = turn(f, chatId)

        sendMessage(f, chatId)
            .statusCode(HttpStatus.CONFLICT.value())
            .body("error.code", equalTo("AGENT_CHAT_TURN_IN_PROGRESS"))
            .body("error.details[0].message", equalTo(running))

        assertThat(ai.takeRequest(300, TimeUnit.MILLISECONDS)).isNull()
    }

    /** ai 의 자리 없음은 429 다 — 5xx 면 Service Connect 가 바쁜 태스크를 빼 버린다. 사용자에게는 503 으로 바뀐다. */
    private fun busy() = MockResponse()
        .setResponseCode(429)
        .setHeader("Content-Type", "application/json")
        .setHeader("Retry-After", "10")
        .setBody("""{"code":"CAPACITY","message":"동시 턴 자리가 다 찼습니다"}""")

    /** 몰림 1 — 거절은 202 전이다. 받아 놓고 30초 뒤 실패로 알리지 않는다. */
    @Test
    fun `ai 가 두 번 다 자리가 없으면 503 과 Retry-After 이고 턴·질문 행이 안 남는다`() {
        val f = fixtures.memberWithNote()
        val chatId = chat(f)
        repeat(2) { ai.enqueue(busy()) }

        sendMessage(f, chatId)
            .statusCode(HttpStatus.SERVICE_UNAVAILABLE.value())
            .header("Retry-After", "10")
            .body("error.code", equalTo("AGENT_CHAT_AI_BUSY"))

        assertThat(turnRepository.findLatestByChatId(chatId)).isNull()
        assertThat(contents(chatId, AgentChatMessageRole.USER)).isEmpty()
    }

    /** 몰림 2 — 한 태스크가 찼다고 전체가 찬 것은 아니다. */
    @Test
    fun `첫 태스크만 차 있으면 한 번 더 보내 202 다`() {
        val f = fixtures.memberWithNote()
        val chatId = chat(f)
        ai.enqueue(busy())
        ai.enqueue(accepted())

        val turnId: String = sendMessage(f, chatId)
            .statusCode(HttpStatus.ACCEPTED.value()).extract().path("data.turnId")

        assertThat(row(turnId).status).isEqualTo(AgentChatTurnStatus.IN_PROGRESS)
        assertThat(ai.takeRequest(1, TimeUnit.SECONDS)).isNotNull
        assertThat(ai.takeRequest(1, TimeUnit.SECONDS)).isNotNull
    }

    /** 몰림 3 — 바쁜 것은 아픈 것이 아니다. 회로가 열리면 30초 동안 전원이 실패한다. */
    @Test
    fun `자리 없음은 회로를 안 연다`() {
        val f = fixtures.memberWithNote()
        repeat(6) {
            val chatId = chat(f)
            repeat(2) { ai.enqueue(busy()) }
            sendMessage(f, chatId).statusCode(HttpStatus.SERVICE_UNAVAILABLE.value())
        }
        val chatId = chat(f)
        ai.enqueue(accepted())

        val turnId: String = sendMessage(f, chatId)
            .statusCode(HttpStatus.ACCEPTED.value()).extract().path("data.turnId")

        assertThat(row(turnId).status).isEqualTo(AgentChatTurnStatus.IN_PROGRESS)
    }

    /** 6 */
    @Test
    fun `남의 대화에는 404 이고 ai 를 안 부른다`() {
        val theirs = fixtures.memberWithNote()
        val mine = fixtures.memberWithNote()
        val chatId = chat(theirs)

        sendMessage(
            mine,
            chatId,
        ).statusCode(HttpStatus.NOT_FOUND.value()).body("error.code", equalTo("AGENT_CHAT_NOT_FOUND"))

        assertThat(ai.takeRequest(300, TimeUnit.MILLISECONDS)).isNull()
    }

    /** 7 */
    @Test
    fun `승인하면 202 로 turnId 를 주고 턴은 IN_PROGRESS 승인은 RESOLVING 이며 ai 에 decision 이 실린다`() {
        val f = fixtures.memberWithNote()
        val chatId = chat(f)
        val turnId = waitingApproval(f, chatId)
        ai.enqueue(accepted())

        resolve(f, chatId).statusCode(HttpStatus.ACCEPTED.value()).body("data.turnId", equalTo(turnId))

        assertThat(row(turnId).status).isEqualTo(AgentChatTurnStatus.IN_PROGRESS)
        assertThat(
            toolApprovalJpaRepository.findByIdOrNull(APPROVAL_ID)?.status,
        ).isEqualTo(ToolApprovalStatus.RESOLVING)
        val recorded = requireNotNull(ai.takeRequest(5, TimeUnit.SECONDS))
        assertThat(recorded.path).isEqualTo("/internal/v1/agent-chats/$chatId/approvals/$APPROVAL_ID/resolve")
        assertThat(recorded.body.readUtf8()).contains("\"decision\":\"APPROVED\"").contains("\"turnId\":\"$turnId\"")
    }

    /** 8 */
    @Test
    fun `ai 가 404 면 APPROVAL_NOT_FOUND 이고 claim 이 되돌아간다`() {
        val f = fixtures.memberWithNote()
        val chatId = chat(f)
        val turnId = waitingApproval(f, chatId)
        ai.enqueue(MockResponse().setResponseCode(404))

        resolve(f, chatId).statusCode(HttpStatus.NOT_FOUND.value()).body("error.code", equalTo("APPROVAL_NOT_FOUND"))

        assertThat(toolApprovalJpaRepository.findByIdOrNull(APPROVAL_ID)?.status).isEqualTo(ToolApprovalStatus.PENDING)
        assertThat(row(turnId).status).isEqualTo(AgentChatTurnStatus.WAITING_APPROVAL)
    }

    /** 몰림 6 — 승인 재개도 자리가 없으면 202 전에 돌려준다. 카드는 살아 있고 잠시 뒤 다시 누른다. */
    @Test
    fun `승인 재개도 두 번 다 자리가 없으면 503 과 Retry-After 이고 카드는 살아 있다`() {
        val f = fixtures.memberWithNote()
        val chatId = chat(f)
        val turnId = waitingApproval(f, chatId)
        repeat(2) { ai.enqueue(busy()) }

        resolve(f, chatId)
            .statusCode(HttpStatus.SERVICE_UNAVAILABLE.value())
            .header("Retry-After", "10")
            .body("error.code", equalTo("AGENT_CHAT_AI_BUSY"))

        assertThat(toolApprovalJpaRepository.findByIdOrNull(APPROVAL_ID)?.status).isEqualTo(ToolApprovalStatus.PENDING)
        assertThat(row(turnId).status).isEqualTo(AgentChatTurnStatus.WAITING_APPROVAL)
    }

    /** 9 */
    @Test
    fun `ai 가 500 이면 오류 응답이고 카드는 살아 있다`() {
        val f = fixtures.memberWithNote()
        val chatId = chat(f)
        val turnId = waitingApproval(f, chatId)
        ai.enqueue(MockResponse().setResponseCode(500))

        val status = resolve(f, chatId).extract().statusCode()

        assertThat(status).isGreaterThanOrEqualTo(500)
        assertThat(toolApprovalJpaRepository.findByIdOrNull(APPROVAL_ID)?.status).isEqualTo(ToolApprovalStatus.PENDING)
        assertThat(row(turnId).status).isEqualTo(AgentChatTurnStatus.WAITING_APPROVAL)
    }

    /** 10 */
    @Test
    fun `더블 클릭하면 하나만 202 이고 ai 는 한 번 불린다`() {
        val f = fixtures.memberWithNote()
        val chatId = chat(f)
        waitingApproval(f, chatId)
        ai.enqueue(accepted())
        val approve = { resolve(f, chatId).extract().statusCode() }

        assertThat(runConcurrently(approve, approve).map { it.getOrThrow() })
            .containsExactlyInAnyOrder(202, 404)
        assertThat(ai.takeRequest(5, TimeUnit.SECONDS)).isNotNull()
        assertThat(ai.takeRequest(300, TimeUnit.MILLISECONDS)).isNull()
    }

    /** 11 */
    @Test
    fun `중지하면 204 이고 부분 답이 남으며 취소 키와 turn_cancelled 가 생긴다`() {
        val f = fixtures.memberWithNote()
        val chatId = chat(f)
        val turnId = turn(f, chatId)
        streams.xadd(turnId, AgentChatFrames.token("안"), AgentChatFrames.token("녕"))

        cancel(f, chatId, turnId).statusCode(HttpStatus.NO_CONTENT.value())

        assertThat(row(turnId).status).isEqualTo(AgentChatTurnStatus.CANCELLED)
        assertThat(contents(chatId, AgentChatMessageRole.ASSISTANT)).containsExactly("안녕")
        assertThat(streams.cancelRequested(turnId)).isTrue()
        assertThat(streams.last(turnId)?.name).isEqualTo("turn_cancelled")
    }

    /** 12 */
    @Test
    fun `두 번 중지해도 둘 다 204 이고 행과 프레임은 한 벌이다`() {
        val f = fixtures.memberWithNote()
        val chatId = chat(f)
        val turnId = turn(f, chatId)
        streams.xadd(turnId, AgentChatFrames.token("안"))

        cancel(f, chatId, turnId).statusCode(HttpStatus.NO_CONTENT.value())
        cancel(f, chatId, turnId).statusCode(HttpStatus.NO_CONTENT.value())

        assertThat(contents(chatId, AgentChatMessageRole.ASSISTANT)).hasSize(1)
        assertThat(streams.names(turnId)).containsExactly("token", "turn_cancelled")
    }

    /** 13 */
    @Test
    fun `승인 대기 턴을 중지하면 승인 행은 그대로이고 히스토리에 카드가 없다`() {
        val f = fixtures.memberWithNote()
        val chatId = chat(f)
        val turnId = waitingApproval(f, chatId)

        cancel(f, chatId, turnId).statusCode(HttpStatus.NO_CONTENT.value())

        assertThat(row(turnId).status).isEqualTo(AgentChatTurnStatus.CANCELLED)
        assertThat(toolApprovalJpaRepository.findByIdOrNull(APPROVAL_ID)?.status).isEqualTo(ToolApprovalStatus.PENDING)
        history(f, chatId).statusCode(200).body("data.activeTurn", nullValue())
    }

    /**
     * 14 — ★ **밀린 것을 히스토리가 한 덩어리로 준다.** 안 그러면 재접속마다 그 턴이 쌓은
     * 프레임을 하나씩 전부 다시 받는다. 커서가 마지막 프레임인 것과 한 몸이다.
     */
    @Test
    fun `도는 턴이면 밀린 것이 실리고 cursor 가 마지막 프레임이다`() {
        val f = fixtures.memberWithNote()
        val chatId = chat(f)
        val turnId = turn(f, chatId)
        streams.xadd(turnId, AgentChatFrames.thinking("전사를 봅니다."))
        val last = streams.xadd(turnId, AgentChatFrames.token("안"))

        history(f, chatId)
            .statusCode(200)
            .body("data.activeTurn.turnId", equalTo(turnId))
            .body("data.cursor", equalTo(last))
            .body("data.messages.findAll { it.role == 'THINKING' }.content", hasItem("전사를 봅니다."))
            .body("data.messages.findAll { it.role == 'ASSISTANT' }.content", hasItem("안"))
    }

    /** 15 */
    @Test
    fun `카드 뒤 재개 중이면 재개 구간이 실리고 cursor 가 그 끝이다`() {
        val f = fixtures.memberWithNote()
        val chatId = chat(f)
        val turnId = waitingApproval(f, chatId)
        streams.xadd(turnId, AgentChatFrames.thinking("생각"))
        streams.xadd(turnId, AgentChatFrames.toolApprovalRequest(APPROVAL_ID, "tc-w", "linear.create_issue"))
        turnRepository.resumeFromApproval(turnId, Instant.now())
        val resolvedId = streams.xadd(turnId, AgentChatFrames.toolApprovalResolved(APPROVAL_ID, "APPROVED"))

        history(f, chatId)
            .statusCode(200)
            // 카드까지는 정산이 이미 DB 에 넣었다. 재구성은 그 뒤 구간만이고 커서도 거기서 끝난다.
            .body("data.cursor", equalTo(resolvedId))
            .body("data.messages.findAll { it.role == 'TOOL' }.toolEvent.decision", hasItem("APPROVED"))
    }

    /** 16 */
    @Test
    fun `도는 턴이 없으면 cursor 가 null 이다`() {
        val f = fixtures.memberWithNote()
        val chatId = chat(f)

        history(f, chatId).statusCode(200).body("data.activeTurn", nullValue()).body("data.cursor", nullValue())
    }

    /** 17 — 재생을 처음부터 하면 된다. 겹치면 web 이 히스토리로 접는다. */
    @Test
    fun `Redis 가 던져도 히스토리는 200 이고 cursor 가 null 이다`() {
        val f = fixtures.memberWithNote()
        val chatId = chat(f)
        val turnId = turn(f, chatId)
        streams.corrupt(turnId)

        history(
            f,
            chatId,
        ).statusCode(200).body("data.activeTurn.turnId", equalTo(turnId)).body("data.cursor", nullValue())
    }

    companion object {
        private const val APPROVAL_ID = "0K9GVJT2C4AP1"
    }
}
