package com.heymoa.agentchat.application

import com.heymoa.agentchat.domain.AgentChatTurnStatus
import com.heymoa.agentchat.domain.ScopeRef
import com.heymoa.agentchat.domain.ScopeRefKind
import com.heymoa.agentchat.domain.ToolApproval
import com.heymoa.agentchat.domain.ToolApprovalDecision
import com.heymoa.note.application.NoteRepository
import com.heymoa.shared.infra.AgentChatTurnContextProperties
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.fixture.Fixtures
import com.heymoa.support.fixture.ToolApprovalStore
import com.heymoa.support.mockserver.MockServers
import com.heymoa.user.application.UserNameHandler
import okhttp3.mockwebserver.MockResponse
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import tools.jackson.databind.json.JsonMapper
import java.time.Clock
import java.time.Instant

/** 턴이 굳힌 노트 상태와 턴 시각이 시작과 재개 요청에 같은 값으로 실리는지, 설정이 꺼지면 빠지는지 봅니다. */
class AgentChatTurnContextIT(
    private val startHandler: StartAgentChatTurnHandler,
    private val resolutionHandler: ToolApprovalResolutionHandler,
    private val dispatchHandler: DispatchAgentChatHandler,
    private val aiClient: AgentChatAiPort,
    private val toolCredentialsHandler: ToolCredentialsHandler,
    private val userNameHandler: UserNameHandler,
    private val turnRepository: AgentChatTurnRepository,
    private val messageRepository: AgentChatMessageRepository,
    private val noteRepository: NoteRepository,
    private val toolApprovalStore: ToolApprovalStore,
    private val fixtures: Fixtures,
    private val clock: Clock,
) : AbstractIntegrationTest() {
    private val server get() = MockServers.ai
    private val mapper = JsonMapper.builder().build()

    private fun handler(enabled: Boolean) = DispatchAgentChatHandler(
        aiClient,
        toolCredentialsHandler,
        userNameHandler,
        turnRepository,
        clock,
        messageRepository,
        AgentChatTurnContextProperties(enabled),
    )

    @Test
    fun `설정을 켜면 시작과 재개가 같은 노트 상태와 턴 시각을 싣고 그 사이 노트가 바뀌어도 값이 같다`() {
        val f = fixtures.memberWithNote()
        val chatId = requireNotNull(fixtures.agentChat(f.userId, f.workspaceId).id)
        val scope = listOf(ScopeRef(ScopeRefKind.NOTE, f.noteId, null))
        val turnId = startHandler.start(f.userId, chatId, "질문", scope)
        server.enqueue(MockResponse().setResponseCode(202))

        handler(true).start(chatId, f.workspaceId, turnId, f.userId, "질문", scope)

        val started = mapper.readTree(server.takeRequest().body.readUtf8())
        val state = started["noteStates"].single()
        assertThat(state["noteId"].asString()).isEqualTo(f.noteId)
        assertThat(state["meetingStatus"].asString()).isEqualTo("NOT_STARTED")
        assertThat(state["analysisFlowStatus"].asString()).isNotBlank()
        assertThat(started["requestedAt"].asString()).endsWith("+09:00")

        // 승인을 기다리는 동안 노트가 바뀝니다
        val note = requireNotNull(noteRepository.findById(f.noteId))
        note.startMeetingBy(f.userId)
        noteRepository.save(note)
        toolApprovalStore.saveAndFlush(
            ToolApproval.create("0K9APPR00001Z", chatId, turnId, f.userId, "linear.create_issue", "요약", null),
        )
        turnRepository.settle(turnId, AgentChatTurnStatus.WAITING_APPROVAL, null, Instant.now())
        val claimed = resolutionHandler.validateAndClaim(
            f.userId,
            chatId,
            "0K9APPR00001Z",
            ToolApprovalDecision.APPROVED,
        )
        server.enqueue(MockResponse().setResponseCode(202))

        handler(true).resume(chatId, "0K9APPR00001Z", ToolApprovalDecision.APPROVED, f.userId, claimed)

        val resumed = mapper.readTree(server.takeRequest().body.readUtf8())
        assertThat(resumed["noteStates"]).isEqualTo(started["noteStates"])
        assertThat(resumed["requestedAt"]).isEqualTo(started["requestedAt"])
    }

    @Test
    fun `설정이 꺼져 있으면 두 필드가 시작과 재개 본문에 없다`() {
        val f = fixtures.memberWithNote()
        val chatId = requireNotNull(fixtures.agentChat(f.userId, f.workspaceId).id)
        val scope = listOf(ScopeRef(ScopeRefKind.NOTE, f.noteId, null))
        val turnId = startHandler.start(f.userId, chatId, "질문", scope)
        server.enqueue(MockResponse().setResponseCode(202))

        dispatchHandler.start(chatId, f.workspaceId, turnId, f.userId, "질문", scope)

        val started = server.takeRequest().body.readUtf8()
        assertThat(started).doesNotContain("noteStates").doesNotContain("requestedAt").contains("\"turnId\"")

        toolApprovalStore.saveAndFlush(
            ToolApproval.create("0K9APPR00002Z", chatId, turnId, f.userId, "linear.create_issue", "요약", null),
        )
        turnRepository.settle(turnId, AgentChatTurnStatus.WAITING_APPROVAL, null, Instant.now())
        val claimed = resolutionHandler.validateAndClaim(
            f.userId,
            chatId,
            "0K9APPR00002Z",
            ToolApprovalDecision.APPROVED,
        )
        server.enqueue(MockResponse().setResponseCode(202))

        dispatchHandler.resume(chatId, "0K9APPR00002Z", ToolApprovalDecision.APPROVED, f.userId, claimed)

        assertThat(server.takeRequest().body.readUtf8()).doesNotContain("noteStates").doesNotContain("requestedAt")
    }
}
