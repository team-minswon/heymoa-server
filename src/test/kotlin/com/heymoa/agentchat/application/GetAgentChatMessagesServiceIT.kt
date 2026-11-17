package com.heymoa.agentchat.application

import com.heymoa.agentchat.application.exception.AgentChatNotFoundException
import com.heymoa.agentchat.domain.AgentChatMessage
import com.heymoa.agentchat.domain.AgentChatMessageRole
import com.heymoa.agentchat.domain.AgentChatTurnStatus
import com.heymoa.agentchat.domain.ApprovalCard
import com.heymoa.agentchat.domain.ScopeRef
import com.heymoa.agentchat.domain.ScopeRefKind
import com.heymoa.agentchat.domain.TurnFailureCode
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.fixture.AgentChatFrames
import com.heymoa.support.fixture.AgentChatMessageStore
import com.heymoa.support.fixture.Fixtures
import com.heymoa.support.fixture.NoteStore
import com.heymoa.support.fixture.TurnStreams
import com.heymoa.support.fixture.WorkspaceMemberStore
import com.heymoa.workspace.application.exception.WorkspaceNotFoundException
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import java.time.Instant

class GetAgentChatMessagesServiceIT(
    private val service: GetAgentChatMessagesService,
    private val agentChatMessageStore: AgentChatMessageStore,
    private val fixtures: Fixtures,
    private val noteStore: NoteStore,
    private val workspaceMemberStore: WorkspaceMemberStore,
    private val startHandler: StartAgentChatTurnHandler,
    private val settleHandler: SettleAgentChatTurnHandler,
    private val turnRepository: AgentChatTurnRepository,
    private val streams: TurnStreams,
    private val toolApprovalStore: com.heymoa.support.fixture.ToolApprovalStore,
) : AbstractIntegrationTest() {

    private fun newChatId(userId: String, workspaceId: String): String =
        requireNotNull(fixtures.agentChat(userId, workspaceId, "대화").id)

    @Test
    fun `채팅 메시지를 시간순으로 반환한다`() {
        val f = fixtures.memberWithNote()
        val chat = fixtures.agentChat(f.userId, f.workspaceId, "대화")
        val chatId = requireNotNull(chat.id)
        agentChatMessageStore.saveAndFlush(AgentChatMessage.createUser(chatId, null, "질문", emptyList()))
        agentChatMessageStore.saveAndFlush(
            AgentChatMessage.createAssistant(chatId, null, "답변", emptyList()),
        )

        val messages = service(f.userId, chatId).messages

        assertThat(messages).hasSize(2)
        assertThat(messages[0].role).isEqualTo(AgentChatMessageRole.USER)
        assertThat(messages[1].content).isEqualTo("답변")
    }

    @Test
    fun `메시지가 자기를 만든 턴을 든다`() {
        val (f, chatId, turnId) = fixtures.liveTurn()
        agentChatMessageStore.saveAndFlush(
            AgentChatMessage.createThinking(chatId, turnId, "먼저 전사를 봅니다."),
        )

        val messages = service(f.userId, chatId).messages

        assertThat(messages.map { it.turnId }).containsOnly(turnId)
        assertThat(messages[1].role).isEqualTo(AgentChatMessageRole.THINKING)
    }

    @Test
    fun `턴이 없는 옛 행은 turnId 가 null 이다`() {
        val f = fixtures.memberWithNote()
        val chatId = newChatId(f.userId, f.workspaceId)
        agentChatMessageStore.saveAndFlush(AgentChatMessage.createUser(chatId, null, "질문", emptyList()))

        assertThat(service(f.userId, chatId).messages.single().turnId).isNull()
    }

    @Test
    fun `TOOL 메시지는 toolEvent와 함께 조회된다`() {
        val f = fixtures.memberWithNote()
        val chat = fixtures.agentChat(f.userId, f.workspaceId, "대화")
        val chatId = requireNotNull(chat.id)
        agentChatMessageStore.saveAndFlush(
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

    @Test
    fun `범위 제목은 조회 시점에 다시 붙는다`() {
        val f = fixtures.memberWithNote()
        val chatId = newChatId(f.userId, f.workspaceId)
        agentChatMessageStore.saveAndFlush(
            AgentChatMessage.createUser(chatId, null, "질문", listOf(ScopeRef(ScopeRefKind.NOTE, f.noteId, "저장 당시 제목"))),
        )
        noteStore.saveAndFlush(f.note.apply { updateTitle("이름이 바뀐 회의") })

        assertThat(service(f.userId, chatId).messages.single().scope.single().title).isEqualTo("이름이 바뀐 회의")
    }

    @Test
    fun `지워진 회의록은 제목이 빈 채로 온다`() {
        val f = fixtures.memberWithNote()
        val chatId = newChatId(f.userId, f.workspaceId)
        agentChatMessageStore.saveAndFlush(
            AgentChatMessage.createUser(chatId, null, "질문", listOf(ScopeRef(ScopeRefKind.NOTE, f.noteId, "지워질 회의"))),
        )
        noteStore.deleteById(f.noteId)
        noteStore.flush()

        val scope = service(f.userId, chatId).messages.single().scope
        assertThat(scope.single().id).isEqualTo(f.noteId)
        assertThat(scope.single().title).isNull()
    }

    @Test
    fun `워크스페이스에서 제거된 유저는 자기 대화도 못 읽는다`() {
        val f = fixtures.memberWithNote()
        val chatId = newChatId(f.userId, f.workspaceId)
        agentChatMessageStore.saveAndFlush(
            AgentChatMessage.createUser(chatId, null, "질문", listOf(ScopeRef(ScopeRefKind.NOTE, f.noteId))),
        )
        workspaceMemberStore.deleteAll(
            workspaceMemberStore.findAll().filter { it.userId == f.userId },
        )

        assertThatThrownBy { service(f.userId, chatId) }
            .isInstanceOf(WorkspaceNotFoundException::class.java)
    }

    @Test
    fun `도는 턴이 있으면 activeTurn 과 lastTurn 이 같은 행이다`() {
        val (f, chatId, turnId) = fixtures.liveTurn()

        val history = service(f.userId, chatId)

        assertThat(history.activeTurn?.id).isEqualTo(turnId)
        assertThat(history.lastTurn?.id).isEqualTo(turnId)
    }

    @Test
    fun `턴이 끝나면 activeTurn 만 비고 lastTurn 은 남는다`() {
        val (f, chatId, turnId) = fixtures.liveTurn()
        turnRepository.settle(turnId, AgentChatTurnStatus.FAILED, TurnFailureCode.UPSTREAM_ERROR, Instant.now())

        val history = service(f.userId, chatId)

        assertThat(history.activeTurn).isNull()
        assertThat(history.lastTurn?.id).isEqualTo(turnId)
        assertThat(history.lastTurn?.failureCode).isEqualTo(TurnFailureCode.UPSTREAM_ERROR)
    }

    @Test
    fun `SERVICE_RESTARTING 으로 끝난 턴은 lastTurn 에 그 코드로 나간다`() {
        val (f, chatId, turnId) = fixtures.liveTurn()
        turnRepository.settle(turnId, AgentChatTurnStatus.FAILED, TurnFailureCode.SERVICE_RESTARTING, Instant.now())

        val history = service(f.userId, chatId)

        assertThat(history.lastTurn?.failureCode).isEqualTo(TurnFailureCode.SERVICE_RESTARTING)
    }

    @Test
    fun `턴이 하나도 없으면 둘 다 null 이다`() {
        val f = fixtures.memberWithNote()
        val chatId = newChatId(f.userId, f.workspaceId)

        val history = service(f.userId, chatId)

        assertThat(history.activeTurn).isNull()
        assertThat(history.lastTurn).isNull()
    }

    @Test
    fun `다른 유저의 채팅은 접근이 거부된다`() {
        val owner = fixtures.memberWithNote()
        val chat = fixtures.agentChat(owner.userId, owner.workspaceId, "대화")
        val other = fixtures.memberWithNote()

        assertThatThrownBy { service(other.userId, requireNotNull(chat.id)) }
            .isInstanceOf(AgentChatNotFoundException::class.java)
    }

    @Test
    fun `도는 턴의 생각과 답 조각이 히스토리에 실린다`() {
        val (f, chatId, turnId) = fixtures.liveTurn()
        streams.xadd(turnId, AgentChatFrames.messageStart())
        streams.xadd(turnId, AgentChatFrames.thinking("전사를 봅니다."))
        streams.xadd(turnId, AgentChatFrames.token("안"))
        val last = streams.xadd(turnId, AgentChatFrames.token("녕"))

        val history = service(f.userId, chatId)

        assertThat(history.messages.map { it.role }).containsExactly(
            AgentChatMessageRole.USER,
            AgentChatMessageRole.THINKING,
            AgentChatMessageRole.ASSISTANT,
        )
        assertThat(history.messages[1].content).isEqualTo("전사를 봅니다.")
        assertThat(history.messages[2].content).isEqualTo("안녕")
        assertThat(history.messages.map { it.turnId }).containsOnly(turnId)
        assertThat(history.cursor).isEqualTo(last)
    }

    @Test
    fun `도는 턴의 행과 정산이 굳힌 행이 같다`() {
        val (f, chatId, turnId) = fixtures.liveTurn()
        streams.xadd(turnId, AgentChatFrames.thinking("전사를 봅니다."))
        streams.xadd(turnId, AgentChatFrames.toolCallStart("tc-1", "note.read", summary = "회의록 읽기"))
        streams.xadd(turnId, AgentChatFrames.toolCallResult("tc-1", "success"))
        val live = liveRows(f.userId, chatId)

        streams.xadd(turnId, AgentChatFrames.messageEnd("끝났습니다"))
        settleHandler.settle(chatId, turnId, Settler.PUMP)

        val settled = liveRows(f.userId, chatId)
        assertThat(settled.last().content).isEqualTo("끝났습니다")
        assertThat(settled.dropLast(1))
            .usingRecursiveFieldByFieldElementComparatorIgnoringFields("createdAt")
            .containsExactlyElementsOf(live)
    }

    private fun liveRows(userId: String, chatId: String) =
        service(userId, chatId).messages.filterNot { it.role == AgentChatMessageRole.USER }

    @Test
    fun `도는 턴의 도구 행이 히스토리에 실린다`() {
        val (f, chatId, turnId) = fixtures.liveTurn()
        streams.xadd(turnId, AgentChatFrames.toolCallStart("tc-1", "note.read", summary = "회의록 읽기"))
        streams.xadd(turnId, AgentChatFrames.toolCallResult("tc-1", "success"))

        val tool = service(f.userId, chatId).messages.single { it.role == AgentChatMessageRole.TOOL }

        assertThat(tool.content).isEqualTo("회의록 읽기")
        assertThat(tool.toolEvent?.tool).isEqualTo("note.read")
        assertThat(tool.toolEvent?.status).isEqualTo("success")
    }

    @Test
    fun `카드 앞 구간은 다시 안 싣는다`() {
        val (f, chatId, turnId) = fixtures.liveTurn()
        streams.xadd(turnId, AgentChatFrames.thinking("카드 앞"))
        streams.xadd(turnId, AgentChatFrames.toolApprovalRequest(APPROVAL_ID, "tc-1", "linear.create_issue"))
        streams.xadd(turnId, AgentChatFrames.thinking("카드 뒤"))
        val last = streams.xadd(turnId, AgentChatFrames.token("답"))

        val history = service(f.userId, chatId)

        assertThat(history.messages.filter { it.role == AgentChatMessageRole.THINKING }.map { it.content })
            .containsExactly("카드 뒤")
        assertThat(history.cursor).isEqualTo(last)
    }

    @Test
    fun `도는 턴이 없으면 커서가 null 이다`() {
        val (f, chatId, turnId) = fixtures.liveTurn()
        streams.xadd(turnId, AgentChatFrames.toolApprovalRequest(APPROVAL_ID, "tc-1", "linear.create_issue"))
        turnRepository.settle(turnId, AgentChatTurnStatus.COMPLETED, null, Instant.now())

        assertThat(service(f.userId, chatId).cursor).isNull()
    }

    @Test
    fun `Redis 가 던지면 커서가 null 이고 히스토리는 나간다`() {
        val (f, chatId, turnId) = fixtures.liveTurn()
        streams.corrupt(turnId)

        val history = service(f.userId, chatId)

        assertThat(history.cursor).isNull()
        assertThat(history.activeTurn?.id).isEqualTo(turnId)
    }

    @Test
    fun `승인 대기 중이면 카드가 인자와 함께 복원된다`() {
        val (f, chatId, turnId) = fixtures.liveTurn()
        saveApproval(chatId, turnId, f.userId, args = """{"title":"배포 게이트"}""")
        turnRepository.settle(turnId, AgentChatTurnStatus.WAITING_APPROVAL, null, Instant.now())

        val card = requireNotNull(service(f.userId, chatId).pendingApproval)

        assertThat(card.approvalId).isEqualTo(APPROVAL_ID)
        assertThat(card.tool).isEqualTo("linear.create_issue")
        assertThat(card.args).contains("배포 게이트")
    }

    @Test
    fun `중지된 옛 턴의 카드는 새 턴 위에 안 뜬다`() {
        val f = fixtures.memberWithNote()
        val chatId = newChatId(f.userId, f.workspaceId)
        val oldTurn = startHandler.start(f.userId, chatId, "질문", emptyList())
        saveApproval(chatId, oldTurn, f.userId, args = null)
        turnRepository.settle(oldTurn, AgentChatTurnStatus.CANCELLED, null, Instant.now())
        startHandler.start(f.userId, chatId, "다른 질문", emptyList())

        assertThat(service(f.userId, chatId).pendingApproval).isNull()
    }

    @Test
    fun `도는 턴이 승인 대기가 아니면 카드를 안 싣는다`() {
        val (f, chatId, turnId) = fixtures.liveTurn()
        saveApproval(chatId, turnId, f.userId, args = null)

        assertThat(service(f.userId, chatId).pendingApproval).isNull()
    }

    @Test
    fun `승인 카드 내용이 대기 중에도 확정 뒤에도 히스토리로 돌아온다`() {
        val (f, chatId, turnId) = fixtures.liveTurn()
        streams.xadd(
            turnId,
            AgentChatFrames.toolApprovalRequest(APPROVAL_ID, "tc-1", "linear.create_issue", "이슈 생성", card = CARD_FRAME),
        )
        settleHandler.settle(chatId, turnId, Settler.PUMP)

        assertThat(service(f.userId, chatId).pendingApproval?.card).isEqualTo(CARD)

        turnRepository.resumeFromApproval(turnId, Instant.now())
        streams.xadd(
            turnId,
            AgentChatFrames.toolApprovalResolved(APPROVAL_ID, "REJECTED"),
            AgentChatFrames.messageEnd("만들지 않았습니다"),
        )
        settleHandler.settle(chatId, turnId, Settler.PUMP)

        val decided = service(f.userId, chatId).messages.single { it.toolEvent?.decision == "REJECTED" }
        assertThat(decided.toolEvent?.card).isEqualTo(CARD)
    }

    @Test
    fun `인자 없는 도구의 카드는 요약만으로 뜬다`() {
        val (f, chatId, turnId) = fixtures.liveTurn()
        saveApproval(chatId, turnId, f.userId, args = null)
        turnRepository.settle(turnId, AgentChatTurnStatus.WAITING_APPROVAL, null, Instant.now())

        val card = requireNotNull(service(f.userId, chatId).pendingApproval)

        assertThat(card.args).isNull()
        assertThat(card.summary).isEqualTo("Linear 이슈를 만듭니다")
    }

    private fun saveApproval(chatId: String, turnId: String, userId: String, args: String?) {
        toolApprovalStore.saveAndFlush(
            com.heymoa.agentchat.domain.ToolApproval.create(
                APPROVAL_ID,
                chatId,
                turnId,
                userId,
                "linear.create_issue",
                "Linear 이슈를 만듭니다",
                args,
            ),
        )
    }

    companion object {
        private const val APPROVAL_ID = "0K9GVJT2C4APM"

        private val CARD_FRAME = mapOf(
            "title" to "이슈를 만들까요?",
            "target" to "HeyMoa 팀",
            "fields" to listOf(mapOf("label" to "라벨", "added" to listOf("버그"), "kept" to listOf("server"))),
            "body" to mapOf("label" to "설명", "text" to "본문"),
            "items" to listOf(mapOf("title" to "APP-1", "fields" to listOf(mapOf("label" to "제목", "value" to "배포")))),
            "extra" to true,
        )

        private val CARD = ApprovalCard(
            title = "이슈를 만들까요?",
            target = "HeyMoa 팀",
            fields = listOf(ApprovalCard.Field("라벨", added = listOf("버그"), kept = listOf("server"))),
            body = ApprovalCard.Body("설명", "본문"),
            items = listOf(ApprovalCard.Item("APP-1", fields = listOf(ApprovalCard.Field("제목", value = "배포")))),
        )
    }
}
