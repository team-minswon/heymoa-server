package com.heymoa.agentchat.application

import com.heymoa.agentchat.domain.AgentChatTurnStatus
import com.heymoa.agentchat.domain.ScopeRef
import com.heymoa.agentchat.domain.ScopeRefKind
import com.heymoa.agentchat.domain.ToolApproval
import com.heymoa.agentchat.domain.ToolApprovalDecision
import com.heymoa.note.application.NoteRepository
import com.heymoa.shared.domain.Language
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.fixture.Fixtures
import com.heymoa.support.fixture.ToolApprovalStore
import com.heymoa.support.mockserver.MockServers
import com.heymoa.user.application.ChangeUserLanguageService
import okhttp3.mockwebserver.MockResponse
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import tools.jackson.databind.json.JsonMapper
import java.time.Instant

/** 턴이 굳힌 노트 상태와 턴 시각이 시작과 재개 요청에 같은 값으로 실리는지, 설정이 꺼지면 빠지는지 봅니다. */
class AgentChatTurnContextIT(
    private val startHandler: StartAgentChatTurnHandler,
    private val changeLanguage: ChangeUserLanguageService,
    private val resolutionHandler: ToolApprovalResolutionHandler,
    private val dispatchHandler: DispatchAgentChatHandler,
    private val turnRepository: AgentChatTurnRepository,
    private val messageRepository: AgentChatMessageRepository,
    private val noteRepository: NoteRepository,
    private val toolApprovalStore: ToolApprovalStore,
    private val fixtures: Fixtures,
) : AbstractIntegrationTest() {
    private val server get() = MockServers.ai
    private val mapper = JsonMapper.builder().build()

    @Test
    fun `시작과 재개가 같은 노트 상태와 턴 시각을 싣고 그 사이 노트가 바뀌어도 값이 같다`() {
        val f = fixtures.memberWithNote()
        changeLanguage(f.userId, Language.EN)
        val chatId = requireNotNull(fixtures.agentChat(f.userId, f.workspaceId).id)
        val scope = listOf(ScopeRef(ScopeRefKind.NOTE, f.noteId, null))
        val turnId = startHandler.start(f.userId, chatId, "질문", scope)
        server.enqueue(MockResponse().setResponseCode(202))

        dispatchHandler.start(chatId, f.workspaceId, turnId, f.userId, "질문", scope)

        val started = mapper.readTree(server.takeRequest().body.readUtf8())
        assertThat(started["language"].stringValue()).isEqualTo("en")
        val state = started["noteStates"].single()
        assertThat(state["noteId"].asString()).isEqualTo(f.noteId)
        assertThat(state["meetingStatus"].asString()).isEqualTo("NOT_STARTED")
        assertThat(state["analysisFlowStatus"].asString()).isNotBlank()
        assertThat(started["requestedAt"].asString()).endsWith("+09:00")

        changeLanguage(f.userId, Language.KO)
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

        dispatchHandler.resume(chatId, "0K9APPR00001Z", ToolApprovalDecision.APPROVED, f.userId, claimed)

        val resumed = mapper.readTree(server.takeRequest().body.readUtf8())
        assertThat(resumed["language"].stringValue()).isEqualTo("en")
        assertThat(resumed["noteStates"]).isEqualTo(started["noteStates"])
        assertThat(resumed["requestedAt"]).isEqualTo(started["requestedAt"])
    }
}
