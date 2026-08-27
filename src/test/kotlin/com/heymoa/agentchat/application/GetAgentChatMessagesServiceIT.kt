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
    private val seqAllocator: AgentChatSeqAllocator,
    private val eventPublishHandler: AgentChatEventPublishHandler,
    private val eventLog: AgentChatEventLog,
    private val toolApprovalJpaRepository: com.heymoa.agentchat.infra.persistence.ToolApprovalJpaRepository,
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

    /**
     * ★ **모든 행이 자기 턴을 든다.**
     *
     * 진행 중인 턴의 `TOOL`·`THINKING` 행은 히스토리와 스트림 백로그 **양쪽에서** 온다.
     * 화면은 이 값으로 두 벌을 접는데, `toolEvent` 에 `toolCallId` 가 없어 **대신 쓸
     * 열쇠가 없다** — 안 실으면 같은 도구 카드가 두 개 그려진다.
     */
    @Test
    fun `메시지가 자기를 만든 턴을 든다`() {
        val f = fixture()
        val chatId = newChatId(f.userId, f.workspaceId)
        // `start` 가 턴 행과 질문 행을 한 트랜잭션으로 넣는다.
        val turnId = startHandler.start(f.userId, chatId, "질문", emptyList()).turnId
        agentChatMessageJpaRepository.saveAndFlush(
            AgentChatMessage.createThinking(chatId, turnId, "먼저 전사를 봅니다."),
        )

        val messages = service(f.userId, chatId).messages

        assertThat(messages.map { it.turnId }).containsOnly(turnId)
        assertThat(messages[1].role).isEqualTo(AgentChatMessageRole.THINKING)
    }

    /** 턴을 지워도 대화 기록은 남는다(`ON DELETE SET NULL`). 옛 행은 null 이다. */
    @Test
    fun `턴이 없는 옛 행은 turnId 가 null 이다`() {
        val f = fixture()
        val chatId = newChatId(f.userId, f.workspaceId)
        agentChatMessageJpaRepository.saveAndFlush(AgentChatMessage.createUser(chatId, null, "질문", emptyList()))

        assertThat(service(f.userId, chatId).messages.single().turnId).isNull()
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

    /**
     * ⚠️ **`agent_chats.last_seq` 는 블록 천장이지 마지막 발급값이 아니다.** 그것을 커서로
     * 내려주면 브라우저가 **미래를 가리킨 채** 지금 블록의 남은 이벤트를 「이보다 큰 것만」
     * 필터로 **에러 없이 전부 버린다** — 답의 뒷부분이 조용히 사라진다.
     */
    @Test
    fun `커서는 블록 천장이 아니라 굳은 마지막 번호다`() {
        val f = fixture()
        val chatId = newChatId(f.userId, f.workspaceId)
        // 블록을 뗀다 — last_seq 가 1000 으로 뛴다.
        seqAllocator.next(chatId)
        eventPublishHandler.publish(chatId, "message_end", """{"messageId":"m1"}""")

        val cursor = requireNotNull(service(f.userId, chatId).cursor)

        assertThat(cursor).isLessThan(AgentChatSeqAllocator.SEQ_BLOCK_SIZE)
        assertThat(cursor).isEqualTo(requireNotNull(eventLog.maxSeq(chatId)))
        assertThat(requireNotNull(agentChatJpaRepository.findById(chatId).orElse(null)).lastSeq)
            .isEqualTo(AgentChatSeqAllocator.SEQ_BLOCK_SIZE)
    }

    /**
     * ★ **`null` 이 아니라 0 이다.** 그것은 「처음부터 다시」가 아니라 **「받을 백로그가 없다」**는
     * 뜻이다 — 번호가 1부터라 `after=0` 은 「전부 달라」이고 빈 로그에는 줄 것이 없다.
     */
    @Test
    fun `대화가 조용했으면 커서가 0 이다`() {
        val f = fixture()
        val chatId = newChatId(f.userId, f.workspaceId)

        assertThat(service(f.userId, chatId).cursor).isZero()
    }

    /**
     * ★ **답이 흐르는 중에 새로고침하는 자리.** `agent_chat_messages` 에는 그 답이 아직
     * 없는데(끝나야 저장된다) 로그의 마지막 번호를 커서로 주면 **이미 흘러간 토큰 뒤**를
     * 가리켜, 재생이 답의 앞부분을 통째로 건너뛴다 — 화면에는 답이 중간부터 나온다.
     *
     * 도는 턴이 있으면 커서는 **그 턴의 시작 경계**다.
     */
    @Test
    fun `도는 턴이 있으면 커서가 그 턴의 시작 경계다`() {
        val f = fixture()
        val chatId = newChatId(f.userId, f.workspaceId)
        // 앞 턴이 끝난 자리. 종료 프레임은 발행 즉시 굳는다.
        eventPublishHandler.publish(chatId, "message_end", """{"messageId":"m1"}""")
        val boundary = requireNotNull(eventLog.maxSeq(chatId))

        // 새 턴이 돌기 시작하고 토큰이 굳는다.
        startHandler.start(f.userId, chatId, "질문", emptyList())
        eventPublishHandler.publish(chatId, "token", """{"delta":"안"}""")
        eventPublishHandler.flushPending(chatId)

        val cursor = requireNotNull(service(f.userId, chatId).cursor)

        assertThat(cursor).isEqualTo(boundary)
        // 굳은 마지막 번호는 이미 그보다 앞서 있다 — 그것을 줬으면 토큰을 건너뛴다.
        assertThat(requireNotNull(eventLog.maxSeq(chatId))).isGreaterThan(cursor)
    }

    /** 앞 턴이 끝났으면 그 답이 히스토리에 있으므로 커서가 굳은 마지막 번호다. */
    @Test
    fun `도는 턴이 없으면 커서가 굳은 마지막 번호다`() {
        val f = fixture()
        val chatId = newChatId(f.userId, f.workspaceId)
        val turnId = startHandler.start(f.userId, chatId, "질문", emptyList()).turnId
        eventPublishHandler.publish(chatId, "token", """{"delta":"안"}""")
        turnRepository.settle(turnId, AgentChatTurnStatus.COMPLETED, null, Instant.now())
        eventPublishHandler.publish(chatId, "message_end", """{"messageId":"m1"}""")

        assertThat(service(f.userId, chatId).cursor).isEqualTo(eventLog.maxSeq(chatId))
    }

    /** 대화의 첫 턴은 앞에 아무것도 없다. 0 이 그 뜻이고, 재생이 처음부터 온다. */
    @Test
    fun `첫 턴의 시작 경계는 0 이다`() {
        val f = fixture()
        val chatId = newChatId(f.userId, f.workspaceId)
        startHandler.start(f.userId, chatId, "질문", emptyList())

        assertThat(service(f.userId, chatId).cursor).isEqualTo(0L)
    }

    /**
     * 발행만 하고 아직 안 굳은 프레임은 커서에 안 든다. **커서가 앞서 나가면** 브라우저가
     * 그 사이 프레임을 이미 받은 것으로 치고 버린다.
     */
    @Test
    fun `굳지 않은 프레임은 커서에 안 든다`() {
        val f = fixture()
        val chatId = newChatId(f.userId, f.workspaceId)
        eventPublishHandler.publish(chatId, "token", """{"delta":"안"}""")

        assertThat(service(f.userId, chatId).cursor).isZero()

        eventPublishHandler.flushPending(chatId)

        assertThat(service(f.userId, chatId).cursor).isEqualTo(1L)
    }

    /**
     * 번호가 대화 스코프라 다른 대화의 발행이 이 대화의 커서를 안 민다. **전역 번호면**
     * 무관한 대화의 활동이 커서를 밀어 이 대화가 늘 뒤처져 보인다.
     *
     * 대화 둘이 **워크스페이스가 다른** 이유: 워크스페이스당 활성 대화가 하나라
     * (`uq_agent_chats_active`) 같은 자리에 둘을 못 세운다.
     */
    @Test
    fun `다른 대화의 발행이 커서를 안 민다`() {
        val f = fixture()
        val g = fixture()
        val mine = newChatId(f.userId, f.workspaceId)
        val other = newChatId(g.userId, g.workspaceId)
        eventPublishHandler.publish(mine, "message_end", """{"messageId":"m1"}""")
        repeat(5) { eventPublishHandler.publish(other, "message_end", """{"messageId":"m2"}""") }

        assertThat(service(f.userId, mine).cursor).isEqualTo(1L)
    }

    /**
     * 카드를 띄운 채 나갔다 돌아오면 인자를 나른 `tool_call_start` 는 이미 버퍼에서 밀려났다.
     * 그래서 그 값이 프레임이 아니라 **행**에 있다.
     */
    @Test
    fun `승인 대기 중이면 카드가 인자와 함께 복원된다`() {
        val f = fixture()
        val chatId = newChatId(f.userId, f.workspaceId)
        val turnId = startHandler.start(f.userId, chatId, "질문", emptyList()).turnId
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
        val f = fixture()
        val chatId = newChatId(f.userId, f.workspaceId)
        val oldTurn = startHandler.start(f.userId, chatId, "질문", emptyList()).turnId
        saveApproval(chatId, oldTurn, f.userId, args = null)
        turnRepository.settle(oldTurn, AgentChatTurnStatus.CANCELLED, null, Instant.now())
        startHandler.start(f.userId, chatId, "다른 질문", emptyList())

        assertThat(service(f.userId, chatId).pendingApproval).isNull()
    }

    @Test
    fun `도는 턴이 승인 대기가 아니면 카드를 안 싣는다`() {
        val f = fixture()
        val chatId = newChatId(f.userId, f.workspaceId)
        val turnId = startHandler.start(f.userId, chatId, "질문", emptyList()).turnId
        saveApproval(chatId, turnId, f.userId, args = null)

        assertThat(service(f.userId, chatId).pendingApproval).isNull()
    }

    /** 인자 없는 도구와 옛 행은 비어 있고, 그때 카드는 요약만으로 묻는다. */
    @Test
    fun `인자 없는 도구의 카드는 요약만으로 뜬다`() {
        val f = fixture()
        val chatId = newChatId(f.userId, f.workspaceId)
        val turnId = startHandler.start(f.userId, chatId, "질문", emptyList()).turnId
        saveApproval(chatId, turnId, f.userId, args = null)
        turnRepository.settle(turnId, AgentChatTurnStatus.WAITING_APPROVAL, null, Instant.now())

        val card = requireNotNull(service(f.userId, chatId).pendingApproval)

        assertThat(card.args).isNull()
        assertThat(card.summary).isEqualTo("Linear 이슈를 만듭니다")
    }

    private fun saveApproval(chatId: String, turnId: String, userId: String, args: String?) {
        toolApprovalJpaRepository.saveAndFlush(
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
    }
}
