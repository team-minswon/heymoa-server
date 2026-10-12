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

    /**
     * ★ **모든 행이 자기 턴을 든다.**
     *
     * 진행 중인 턴의 `TOOL`·`THINKING` 행은 히스토리와 스트림 백로그 **양쪽에서** 온다.
     * 화면은 이 값으로 두 벌을 접는데, `toolEvent` 에 `toolCallId` 가 없어 **대신 쓸
     * 열쇠가 없다** — 안 실으면 같은 도구 카드가 두 개 그려진다.
     */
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

    /** 턴을 지워도 대화 기록은 남는다(`ON DELETE SET NULL`). 옛 행은 null 이다. */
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

    /**
     * 저장된 제목이 아니라 **읽을 때의 제목**이 온다. JSONB 는 대화가 진행되던 시점의 값을 들고
     * 있고, 그것을 그대로 보여주면 이름이 바뀐 회의록이 옛 이름으로 남는다.
     */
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

    /**
     * cascade 사슬이 끊긴 자리다. 회의록을 지워도 대화는 남고, 죽은 id 는 **읽을 때** 빈 제목이
     * 된다. 삭제와 권한 상실을 같은 값으로 접는다 — 갈라 표시하면 「거기 무언가 있었다」가 샌다.
     */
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

    /**
     * **한 번 읽고 둘을 파생한다.** 두 번 읽으면 READ_COMMITTED 에서 서로 다른 스냅샷을 봐서,
     * 그 사이 새 턴이 시작되면 `activeTurn=null` 인데 `lastTurn=IN_PROGRESS` 같은
     * **자기모순 응답**이 나간다.
     */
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

    /**
     * ★ **밀린 것은 히스토리가 한 덩어리로 준다.** 그래서 커서가 마지막 프레임이다 — 이 둘은
     * 한 몸이라 따로 못 움직인다. 커서만 옮기면 생각·도구가 어디에서도 안 오고, 행만 실으면
     * 스트림이 같은 것을 또 보낸다.
     */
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

    /**
     * ★ **정산 전에 보던 화면과 정산 뒤 화면이 같아야 한다.**
     *
     * 프레임을 행으로 옮기는 규칙이 두 곳에 있으면 어긋나는데 **그 어긋남은 오류를 안 낸다** —
     * 사용자 눈에는 답이 끝나는 순간 글자가 바뀐 것으로 보일 뿐이다. 정산과 재구성이
     * [TurnRows] 를 같이 쓰는 것이 그것을 막고, 다시 갈라지면 여기가 빨개진다.
     *
     * `createdAt` 만 뺀다 — 재구성은 프레임 시각이고 굳은 행은 감사 필드다.
     */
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
        // 답 행 하나가 는다. 그 앞은 글자 하나 안 달라져야 한다.
        assertThat(settled.last().content).isEqualTo("끝났습니다")
        assertThat(settled.dropLast(1))
            .usingRecursiveFieldByFieldElementComparatorIgnoringFields("createdAt")
            .containsExactlyElementsOf(live)
    }

    private fun liveRows(userId: String, chatId: String) =
        service(userId, chatId).messages.filterNot { it.role == AgentChatMessageRole.USER }

    /** 도구 행도 같이 와야 한다. 답만 실으면 새로고침에서 도구 카드가 사라진다(APP-627). */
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

    /** 카드까지의 행은 정산이 이미 DB 에 넣었다. 그 뒤 구간만 재구성해야 두 벌이 안 된다. */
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

    /** 처음부터 재생하면 된다. 겹치면 web 이 히스토리로 접는다 — 히스토리가 안 나가는 쪽이 더 나쁘다. */
    @Test
    fun `Redis 가 던지면 커서가 null 이고 히스토리는 나간다`() {
        val (f, chatId, turnId) = fixtures.liveTurn()
        streams.corrupt(turnId)

        val history = service(f.userId, chatId)

        assertThat(history.cursor).isNull()
        assertThat(history.activeTurn?.id).isEqualTo(turnId)
    }

    /**
     * 카드를 띄운 채 나갔다 돌아오면 인자를 나른 `tool_call_start` 는 이미 버퍼에서 밀려났다.
     * 그래서 그 값이 프레임이 아니라 **행**에 있다.
     */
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

    /**
     * ★ **상태로 안 가르면** 중지된 옛 턴의 `PENDING` 행이 새 턴 위에 **「눌러도 404 인 카드」**로
     * 뜬다 — 만료를 안 두므로 그 행이 저절로 사라지지 않는다.
     */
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

    /** 카드 내용은 정산이 승인 행에 굳히고, 확정되면 승인 기록 행도 같은 카드를 든다. 새로고침 뒤에도 같은 카드를 그린다. */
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

    /** 인자 없는 도구와 옛 행은 비어 있고, 그때 카드는 요약만으로 묻는다. */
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

        /** ai 가 쓰는 모양. 모르는 키(`extra`)는 버려진다. */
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
