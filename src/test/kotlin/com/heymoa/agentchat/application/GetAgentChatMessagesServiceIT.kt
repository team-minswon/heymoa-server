package com.heymoa.agentchat.application

import com.heymoa.agentchat.application.exception.AgentChatNotFoundException
import com.heymoa.agentchat.domain.AgentChat
import com.heymoa.agentchat.domain.AgentChatMessage
import com.heymoa.agentchat.domain.AgentChatMessageRole
import com.heymoa.agentchat.domain.AgentChatTurnStatus
import com.heymoa.agentchat.domain.ScopeRef
import com.heymoa.agentchat.domain.ScopeRefKind
import com.heymoa.agentchat.domain.TurnFailureCode
import com.heymoa.agentchat.infra.persistence.AgentChatJpaRepository
import com.heymoa.agentchat.infra.persistence.AgentChatMessageJpaRepository
import com.heymoa.note.infra.persistence.NoteJpaRepository
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.fixture.Fixtures
import com.heymoa.workspace.application.exception.WorkspaceNotFoundException
import com.heymoa.workspace.infra.persistence.WorkspaceMemberJpaRepository
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import java.time.Instant

class GetAgentChatMessagesServiceIT(
    private val service: GetAgentChatMessagesService,
    private val agentChatJpaRepository: AgentChatJpaRepository,
    private val agentChatMessageJpaRepository: AgentChatMessageJpaRepository,
    private val fixtures: Fixtures,
    private val noteJpaRepository: NoteJpaRepository,
    private val workspaceMemberJpaRepository: WorkspaceMemberJpaRepository,
    private val startHandler: StartAgentChatTurnHandler,
    private val turnRepository: AgentChatTurnRepository,
) : AbstractIntegrationTest() {
    private fun fixture() = fixtures.memberWithNote()

    private fun newChatId(userId: String, workspaceId: String): String =
        requireNotNull(agentChatJpaRepository.saveAndFlush(AgentChat.create(userId, workspaceId, "대화")).id)

    @Test
    fun `채팅 메시지를 시간순으로 반환한다`() {
        val f = fixture()
        val chat = agentChatJpaRepository.saveAndFlush(AgentChat.create(f.userId, f.workspaceId, "대화"))
        val chatId = requireNotNull(chat.id)
        agentChatMessageJpaRepository.saveAndFlush(AgentChatMessage.createUser(chatId, null, "질문", emptyList()))
        agentChatMessageJpaRepository.saveAndFlush(
            AgentChatMessage.createAssistant(chatId, null, "답변", emptyList()),
        )

        val messages = service(f.userId, chatId).messages

        assertThat(messages).hasSize(2)
        assertThat(messages[0].role).isEqualTo(AgentChatMessageRole.USER)
        assertThat(messages[1].content).isEqualTo("답변")
    }

    @Test
    fun `TOOL 메시지는 toolEvent와 함께 조회된다`() {
        val f = fixture()
        val chat = agentChatJpaRepository.saveAndFlush(AgentChat.create(f.userId, f.workspaceId, "대화"))
        val chatId = requireNotNull(chat.id)
        agentChatMessageJpaRepository.saveAndFlush(
            AgentChatMessage.createTool(
                chatId,
                null,
                "테스트님이 승인 → Linear 이슈 생성",
                "linear.create_issue",
                "APPROVED",
                null,
                null,
            ),
        )

        val message = service(f.userId, chatId).messages.single()

        assertThat(message.role).isEqualTo(AgentChatMessageRole.TOOL)
        val toolEvent = requireNotNull(message.toolEvent)
        assertThat(toolEvent.tool).isEqualTo("linear.create_issue")
        assertThat(toolEvent.decision).isEqualTo("APPROVED")
        assertThat(toolEvent.status).isNull()
        assertThat(toolEvent.url).isNull()
    }

    /**
     * 저장된 제목이 아니라 **읽을 때의 제목**이 온다. JSONB 는 대화가 진행되던 시점의 값을 들고
     * 있고, 그것을 그대로 보여주면 이름이 바뀐 회의록이 옛 이름으로 남는다.
     */
    @Test
    fun `범위 제목은 조회 시점에 다시 붙는다`() {
        val f = fixture()
        val chatId = newChatId(f.userId, f.workspaceId)
        agentChatMessageJpaRepository.saveAndFlush(
            AgentChatMessage.createUser(chatId, null, "질문", listOf(ScopeRef(ScopeRefKind.NOTE, f.noteId, "저장 당시 제목"))),
        )
        noteJpaRepository.saveAndFlush(f.note.apply { updateTitle("이름이 바뀐 회의") })

        assertThat(service(f.userId, chatId).messages.single().scope.single().title).isEqualTo("이름이 바뀐 회의")
    }

    /**
     * cascade 사슬이 끊긴 자리다. 회의록을 지워도 대화는 남고, 죽은 id 는 **읽을 때** 빈 제목이
     * 된다. 삭제와 권한 상실을 같은 값으로 접는다 — 갈라 표시하면 「거기 무언가 있었다」가 샌다.
     */
    @Test
    fun `지워진 회의록은 제목이 빈 채로 온다`() {
        val f = fixture()
        val chatId = newChatId(f.userId, f.workspaceId)
        agentChatMessageJpaRepository.saveAndFlush(
            AgentChatMessage.createUser(chatId, null, "질문", listOf(ScopeRef(ScopeRefKind.NOTE, f.noteId, "지워질 회의"))),
        )
        noteJpaRepository.deleteById(f.noteId)
        noteJpaRepository.flush()

        val scope = service(f.userId, chatId).messages.single().scope
        // 항목 자체는 안 사라진다 — 그때 무엇을 봤는지는 기록이고, 살아 있는지만 지금 판정한다.
        assertThat(scope.single().id).isEqualTo(f.noteId)
        assertThat(scope.single().title).isNull()
    }

    /**
     * 재검증이 노트·프로젝트의 **지금 제목**을 다시 당기므로, 소유권만 보면 워크스페이스에서
     * 제거된 사람이 자기 옛 대화를 통해 그 뒤의 제목 변경까지 계속 읽는다. 중계는 이미 현재
     * 멤버십을 보고 있었고 여기만 빠져 있었다.
     */
    @Test
    fun `워크스페이스에서 제거된 유저는 자기 대화도 못 읽는다`() {
        val f = fixture()
        val chatId = newChatId(f.userId, f.workspaceId)
        agentChatMessageJpaRepository.saveAndFlush(
            AgentChatMessage.createUser(chatId, null, "질문", listOf(ScopeRef(ScopeRefKind.NOTE, f.noteId))),
        )
        workspaceMemberJpaRepository.deleteAll(
            workspaceMemberJpaRepository.findAll().filter { it.userId == f.userId },
        )

        assertThatThrownBy { service(f.userId, chatId) }
            .isInstanceOf(WorkspaceNotFoundException::class.java)
    }

    /**
     * **한 번 읽고 둘을 파생한다.** 두 번 읽으면 READ_COMMITTED 에서 서로 다른 스냅샷을 봐서,
     * 그 사이 새 턴이 시작되면 `activeTurn=null` 인데 `lastTurn=IN_PROGRESS` 같은
     * **자기모순 응답**이 나간다.
     */
    @Test
    fun `도는 턴이 있으면 activeTurn 과 lastTurn 이 같은 행이다`() {
        val f = fixture()
        val chatId = newChatId(f.userId, f.workspaceId)
        val turnId = startHandler.start(f.userId, chatId, "질문", emptyList()).turnId

        val history = service(f.userId, chatId)

        assertThat(history.activeTurn?.id).isEqualTo(turnId)
        assertThat(history.lastTurn?.id).isEqualTo(turnId)
    }

    @Test
    fun `턴이 끝나면 activeTurn 만 비고 lastTurn 은 남는다`() {
        val f = fixture()
        val chatId = newChatId(f.userId, f.workspaceId)
        val turnId = startHandler.start(f.userId, chatId, "질문", emptyList()).turnId
        turnRepository.settle(turnId, AgentChatTurnStatus.FAILED, TurnFailureCode.UPSTREAM_ERROR, Instant.now())

        val history = service(f.userId, chatId)

        assertThat(history.activeTurn).isNull()
        assertThat(history.lastTurn?.id).isEqualTo(turnId)
        assertThat(history.lastTurn?.failureCode).isEqualTo(TurnFailureCode.UPSTREAM_ERROR)
    }

    @Test
    fun `턴이 하나도 없으면 둘 다 null 이다`() {
        val f = fixture()
        val chatId = newChatId(f.userId, f.workspaceId)

        val history = service(f.userId, chatId)

        assertThat(history.activeTurn).isNull()
        assertThat(history.lastTurn).isNull()
    }

    @Test
    fun `다른 유저의 채팅은 접근이 거부된다`() {
        val owner = fixture()
        val chat = agentChatJpaRepository.saveAndFlush(
            AgentChat.create(owner.userId, owner.workspaceId, "대화"),
        )
        val other = fixture()

        assertThatThrownBy { service(other.userId, requireNotNull(chat.id)) }
            .isInstanceOf(AgentChatNotFoundException::class.java)
    }
}
