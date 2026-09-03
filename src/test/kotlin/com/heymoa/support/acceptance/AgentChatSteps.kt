package com.heymoa.support.acceptance

import com.heymoa.agentchat.application.FailStaleAgentChatTurnsService
import com.heymoa.support.fixture.Frame
import com.heymoa.support.fixture.TurnStreams
import com.heymoa.support.mockserver.MockServers
import com.heymoa.support.sse.SseStream
import com.heymoa.user.domain.User
import com.heymoa.workspace.domain.WorkspaceMemberRole
import io.restassured.response.ValidatableResponse
import okhttp3.mockwebserver.MockResponse
import org.springframework.core.env.Environment
import org.springframework.stereotype.Component

/** agent 채팅 인수 테스트 단계. ai 노릇은 [프레임을_쓴다] 가 한다 — 프레임은 테스트가 스트림에 쓴다. */
@Component
class AgentChatSteps(
    private val auth: AcceptanceAuth,
    private val 워크스페이스단계: WorkspaceSteps,
    private val streams: TurnStreams,
    private val 워치독: FailStaleAgentChatTurnsService,
    private val environment: Environment,
) {
    // ── 준비 ──────────────────────────────────────────────

    /** 워크스페이스에 속한 사용자와 그 사람의 대화 하나. */
    fun 사용자와_대화를_준비한다(이름: String, 이메일: String): Pair<User, String> {
        val 사용자 = 워크스페이스단계.사용자를_만든다(이름, 이메일)
        val 제품팀 = 워크스페이스단계.워크스페이스를_만든다("제품팀")
        워크스페이스단계.참여시킨다(제품팀, 사용자, WorkspaceMemberRole.MEMBER)
        val 대화ID: String = auth.로그인한(사용자)
            .body(mapOf("title" to null))
            .post("/v1/workspaces/${제품팀.id}/agent-chats")
            .then()
            .statusCode(201)
            .extract()
            .path("data.chatId")
        return 사용자 to 대화ID
    }

    fun ai가_받는다() {
        MockServers.ai.enqueue(MockResponse().setResponseCode(202))
    }

    fun ai가_거절한다(status: Int = 500) {
        MockServers.ai.enqueue(MockResponse().setResponseCode(status))
    }

    /** ai 노릇. 프레임을 턴 스트림에 쓰고 entry id 를 돌려준다. */
    fun 프레임을_쓴다(턴ID: String, vararg 프레임: Frame): List<String> = streams.xadd(턴ID, *프레임)

    // ── 실행 ──────────────────────────────────────────────

    /** 질문을 보내고 `202` 가 준 턴 id 를 돌려준다. */
    fun 질문한다(사용자: User, 대화ID: String, 질문: String): String = auth.로그인한(사용자)
        .body(mapOf("message" to 질문))
        .post("/v1/agent-chats/$대화ID/messages")
        .then()
        .statusCode(202)
        .extract()
        .path("data.turnId")

    fun 스트림을_연다(사용자: User, 대화ID: String, 턴ID: String, after: String? = null): SseStream = SseStream.open(
        requireNotNull(environment.getProperty("local.server.port")).toInt(),
        "/v1/agent-chats/$대화ID/turns/$턴ID/events",
        auth.인증쿠키(사용자),
        after,
    )

    fun 히스토리를_조회한다(사용자: User, 대화ID: String): ValidatableResponse = auth.로그인한(사용자)
        .get("/v1/agent-chats/$대화ID/messages")
        .then()

    fun 중지한다(사용자: User, 대화ID: String, 턴ID: String): ValidatableResponse = auth.로그인한(사용자)
        .post("/v1/agent-chats/$대화ID/turns/$턴ID/cancel")
        .then()

    fun 승인한다(사용자: User, 대화ID: String, 승인ID: String): ValidatableResponse = auth.로그인한(사용자)
        .body(mapOf("decision" to "APPROVED"))
        .post("/v1/agent-chats/$대화ID/approvals/$승인ID/resolve")
        .then()

    fun 워치독을_한_번_돌린다(): Int = 워치독()

    // ── 확인 ──────────────────────────────────────────────

    fun 취소가_요청됐다(턴ID: String): Boolean = streams.cancelRequested(턴ID)
}
