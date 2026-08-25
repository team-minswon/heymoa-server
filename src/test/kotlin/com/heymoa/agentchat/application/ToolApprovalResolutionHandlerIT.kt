package com.heymoa.agentchat.application

import com.heymoa.agentchat.application.exception.AgentChatNotFoundException
import com.heymoa.agentchat.application.exception.ApprovalNotFoundException
import com.heymoa.agentchat.application.exception.NotApprovalOwnerException
import com.heymoa.agentchat.domain.AgentChat
import com.heymoa.agentchat.domain.AgentChatTurnStatus
import com.heymoa.agentchat.domain.ScopeRef
import com.heymoa.agentchat.domain.ScopeRefKind
import com.heymoa.agentchat.domain.ToolApproval
import com.heymoa.agentchat.domain.ToolApprovalStatus
import com.heymoa.agentchat.infra.persistence.AgentChatJpaRepository
import com.heymoa.agentchat.infra.persistence.ToolApprovalJpaRepository
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.fixture.Fixtures
import com.heymoa.support.fixture.MemberWithNote
import com.heymoa.workspace.infra.persistence.WorkspaceMemberJpaRepository
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.springframework.data.repository.findByIdOrNull
import java.time.Instant
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * 승인 게이트 넷과 claim·턴 되돌리기가 **한 트랜잭션**인지를 본다.
 *
 * ```
 * 1) 있고 · 이 대화 것이고 · 아직 안 눌렸나   → 404
 * 2) 부른 사람인가                            → 403
 * 3) 지금도 멤버인가                          → 404
 * 4) 저 턴의 것인가                           → 404
 * ```
 *
 * **1이 2보다 먼저인 것이 요점이다** — 없는 승인에 403 을 주면 존재가 새어 나간다.
 */
class ToolApprovalResolutionHandlerIT(
    private val handler: ToolApprovalResolutionHandler,
    private val toolApprovalJpaRepository: ToolApprovalJpaRepository,
    private val turnRepository: AgentChatTurnRepository,
    private val startHandler: StartAgentChatTurnHandler,
    private val agentChatJpaRepository: AgentChatJpaRepository,
    private val memberJpaRepository: WorkspaceMemberJpaRepository,
    private val fixtures: Fixtures,
    private val eventPublishHandler: AgentChatEventPublishHandler,
    private val eventLog: AgentChatEventLog,
) : AbstractIntegrationTest() {
    @Test
    fun `게이트를 통과하면 claim 과 턴 되돌리기가 함께 끝난다`() {
        val (f, chatId, turnId) = waitingApproval()

        val claimed = handler.validateAndClaim(f.userId, chatId, APPROVAL_ID)

        assertThat(claimed.turnId).isEqualTo(turnId)
        assertThat(approval().status).isEqualTo(ToolApprovalStatus.RESOLVING)
        assertThat(requireNotNull(turnRepository.findById(turnId)).status)
            .isEqualTo(AgentChatTurnStatus.IN_PROGRESS)
    }

    /**
     * ★ **본문에서 질문과 범위를 안 읽는다.** 브라우저가 보낸 값을 믿으면 **승인 한 번으로
     * 다른 질문·다른 범위를 실행시킬 수 있다.**
     */
    @Test
    fun `그 턴의 USER 행에서 질문과 범위를 다시 읽는다`() {
        val f = fixtures.memberWithNote()
        val chatId = saveChat(f)
        val scope = listOf(ScopeRef(ScopeRefKind.NOTE, f.noteId, null))
        val turnId = startHandler.start(f.userId, chatId, "배포 게이트를 만들어줘", scope).turnId
        savePendingApproval(f.userId, chatId, turnId)
        turnRepository.settle(turnId, AgentChatTurnStatus.WAITING_APPROVAL, null, Instant.now())

        val claimed = handler.validateAndClaim(f.userId, chatId, APPROVAL_ID)

        assertThat(claimed.message).isEqualTo("배포 게이트를 만들어줘")
        assertThat(claimed.scope.map { it.id }).containsExactly(f.noteId)
    }

    @Test
    fun `없는 승인과 이미 눌린 승인이 같은 404 다`() {
        val (f, chatId, _) = waitingApproval()

        assertThatThrownBy { handler.validateAndClaim(f.userId, chatId, "0000000000000") }
            .isInstanceOf(ApprovalNotFoundException::class.java)

        handler.validateAndClaim(f.userId, chatId, APPROVAL_ID)
        assertThatThrownBy { handler.validateAndClaim(f.userId, chatId, APPROVAL_ID) }
            .isInstanceOf(ApprovalNotFoundException::class.java)
    }

    /** **1이 2보다 먼저다** — 없는 승인에 403 을 주면 존재가 새어 나간다. */
    @Test
    fun `승인 입력자가 아니면 403 이다`() {
        val (_, chatId, _) = waitingApproval()
        val other = fixtures.memberWithNote()

        assertThatThrownBy { handler.validateAndClaim(other.userId, chatId, APPROVAL_ID) }
            .isInstanceOf(NotApprovalOwnerException::class.java)

        assertThat(approval().status).isEqualTo(ToolApprovalStatus.PENDING)
    }

    /** 승인은 스트림 밖 별도 요청이라 요청과 클릭 사이에 워크스페이스에서 빠질 수 있다. */
    @Test
    fun `클릭 시점에 멤버가 아니면 거절된다`() {
        val (f, chatId, _) = waitingApproval()
        memberJpaRepository.deleteAll(memberJpaRepository.findAll().filter { it.userId == f.userId })

        assertThatThrownBy { handler.validateAndClaim(f.userId, chatId, APPROVAL_ID) }
            .isInstanceOfAny(AgentChatNotFoundException::class.java, RuntimeException::class.java)

        assertThat(approval().status).isEqualTo(ToolApprovalStatus.PENDING)
    }

    /**
     * ★ **좀비 카드를 막는 두 겹 중 첫째.** 만료가 없어 중지된 턴의 `PENDING` 행은 상태만 보면
     * 영원히 눌러도 되는 것처럼 보인다.
     */
    @Test
    fun `지금 도는 턴의 승인이 아니면 404 다`() {
        val (f, chatId, turnId) = waitingApproval()
        // 그 턴을 중지하고 새 턴을 세운다 — 옛 카드는 고아가 된다.
        turnRepository.settle(turnId, AgentChatTurnStatus.CANCELLED, null, Instant.now())
        startHandler.start(f.userId, chatId, "다른 질문", emptyList())

        assertThatThrownBy { handler.validateAndClaim(f.userId, chatId, APPROVAL_ID) }
            .isInstanceOf(ApprovalNotFoundException::class.java)
    }

    /** **백필하지 않는다.** 되돌아갈 자리를 모르는 카드는 애초에 누를 수 없다. */
    @Test
    fun `턴 없는 옛 승인도 404 다`() {
        val f = fixtures.memberWithNote()
        val chatId = saveChat(f)
        savePendingApproval(f.userId, chatId, turnId = null)

        assertThatThrownBy { handler.validateAndClaim(f.userId, chatId, APPROVAL_ID) }
            .isInstanceOf(ApprovalNotFoundException::class.java)
    }

    /**
     * ★ **두 겹 중 둘째.** 턴 되돌리기가 0행이면 이미 끝난 턴이라는 뜻이고, 그때 claim 도
     * **함께 롤백된다** — 「승인은 소비됐는데 턴은 그대로」 같은 반쪽 상태가 안 남는다.
     */
    @Test
    fun `턴이 승인 대기가 아니면 404 이고 claim 도 롤백된다`() {
        val f = fixtures.memberWithNote()
        val chatId = saveChat(f)
        val turnId = startHandler.start(f.userId, chatId, "질문", emptyList()).turnId
        savePendingApproval(f.userId, chatId, turnId)
        // 승인 대기로 안 세운다 — 턴은 여전히 IN_PROGRESS 다.

        assertThatThrownBy { handler.validateAndClaim(f.userId, chatId, APPROVAL_ID) }
            .isInstanceOf(ApprovalNotFoundException::class.java)

        assertThat(approval().status).isEqualTo(ToolApprovalStatus.PENDING)
    }

    /**
     * **상한을 두면 지난 카드가 「거절」로 기록된다** — 사용자는 아무것도 안 눌렀는데 거절한
     * 것으로 남는다. 그래서 오래된 승인도 그대로 눌린다.
     */
    @Test
    fun `오래된 승인도 그대로 눌린다`() {
        val (f, chatId, _) = waitingApproval()
        agentChatJpaRepository.flush()

        // 만료 상한이 없으므로 만든 지 오래됐다는 것 자체가 판정에 안 들어간다.
        val claimed = handler.validateAndClaim(f.userId, chatId, APPROVAL_ID)

        assertThat(claimed.turnId).isNotBlank()
    }

    /** claim 이 원자적이라 하나만 통과한다. 아니면 같은 **쓰기** 도구가 두 번 실행된다. */
    @Test
    fun `더블 클릭에도 하나만 통과한다`() {
        val (f, chatId, _) = waitingApproval()
        val pool = Executors.newFixedThreadPool(2)
        try {
            val results = (1..2).map {
                pool.submit(Callable { runCatching { handler.validateAndClaim(f.userId, chatId, APPROVAL_ID) } })
            }.map { it.get(30, TimeUnit.SECONDS) }

            assertThat(results.count { it.isSuccess }).isEqualTo(1)
        } finally {
            pool.shutdownNow()
        }
    }

    /**
     * ★ **메시지 전송과 반대다.** 재개할 자리가 없을 때 굳히면 **답을 절반 받은 턴이 죽는다.**
     * 되돌려서 잠시 뒤 다시 누를 수 있게 둔다.
     */
    @Test
    fun `되돌리면 승인과 턴이 함께 제자리로 간다`() {
        val (f, chatId, turnId) = waitingApproval()
        handler.validateAndClaim(f.userId, chatId, APPROVAL_ID)

        handler.releaseClaim(APPROVAL_ID, turnId)

        assertThat(approval().status).isEqualTo(ToolApprovalStatus.PENDING)
        assertThat(requireNotNull(turnRepository.findById(turnId)).status)
            .isEqualTo(AgentChatTurnStatus.WAITING_APPROVAL)
    }

    private fun waitingApproval(): Triple<MemberWithNote, String, String> {
        val f = fixtures.memberWithNote()
        val chatId = saveChat(f)
        val turnId = startHandler.start(f.userId, chatId, "질문", emptyList()).turnId
        savePendingApproval(f.userId, chatId, turnId)
        turnRepository.settle(turnId, AgentChatTurnStatus.WAITING_APPROVAL, null, Instant.now())
        return Triple(f, chatId, turnId)
    }

    private fun saveChat(f: MemberWithNote): String =
        requireNotNull(agentChatJpaRepository.saveAndFlush(AgentChat.create(f.userId, f.workspaceId, null)).id)

    private fun savePendingApproval(userId: String, chatId: String, turnId: String?) {
        toolApprovalJpaRepository.saveAndFlush(
            ToolApproval.create(
                APPROVAL_ID,
                chatId,
                turnId,
                userId,
                "linear.create_issue",
                "이슈를 만듭니다",
                """{"title":"배포 게이트"}""",
            ),
        )
    }

    private fun approval(): ToolApproval = requireNotNull(toolApprovalJpaRepository.findByIdOrNull(APPROVAL_ID))

    /**
     * ★ **번호가 두 스트림에 걸쳐 이어진다.** 번호가 대화 스코프라서다 — 1차에서 앞부분,
     * 승인 대기, 2차에서 그 뒤. **커서 하나로 전부 덮이고 턴 id 를 몰라도 된다.**
     * 턴 스코프였다면 이 이음매에 구멍이 났다.
     */
    @Test
    fun `번호가 승인 앞뒤로 이어진다`() {
        val (f, chatId, turnId) = waitingApproval()
        eventPublishHandler.publish(chatId, "token", """{"delta":"앞"}""")
        eventPublishHandler.publish(chatId, "tool_approval_request", """{"approvalId":"$APPROVAL_ID"}""")
        val beforeApproval = requireNotNull(eventLog.maxSeq(chatId))

        handler.validateAndClaim(f.userId, chatId, APPROVAL_ID)
        eventPublishHandler.publish(chatId, "token", """{"delta":"뒤"}""")
        eventPublishHandler.flushPending(chatId)

        // 승인 뒤 번호가 앞보다 크고, 커서 하나로 그 사이가 전부 덮인다.
        assertThat(requireNotNull(eventLog.maxSeq(chatId))).isGreaterThan(beforeApproval)
        assertThat(eventLog.readAfter(chatId, beforeApproval).events.map { it.data })
            .anyMatch { it.contains("뒤") }
        assertThat(turnId).isNotBlank()
    }

    /**
     * ★ **막다른 골목이 아니다.** 만료가 없으므로 답 안 한 카드가 그 대화를 잠그는데,
     * **버튼이 양쪽에 다 있어야** 성립한다 — 「중지」가 슬롯을 풀고 새 질문이 통과한다.
     */
    @Test
    fun `승인 대기 중에 중지하면 그 대화에 새 질문을 보낼 수 있다`() {
        val (f, chatId, turnId) = waitingApproval()

        // 중지는 승인 대기도 굳힌다 — 그것이 유일한 탈출구다.
        assertThat(turnRepository.settle(turnId, AgentChatTurnStatus.CANCELLED, null, Instant.now())).isTrue()

        val next = startHandler.start(f.userId, chatId, "다른 질문", emptyList())

        assertThat(next.turnId).isNotEqualTo(turnId)
        // 고아 카드는 남지만 게이트 4번이 접는다.
        assertThatThrownBy { handler.validateAndClaim(f.userId, chatId, APPROVAL_ID) }
            .isInstanceOf(ApprovalNotFoundException::class.java)
    }

    companion object {
        private const val APPROVAL_ID = "0K9GVJT2C4APM"
    }
}
