package com.heymoa.agentchat.infra.persistence

import com.heymoa.agentchat.application.AgentChatTurnRepository
import com.heymoa.agentchat.application.ToolApprovalRepository
import com.heymoa.agentchat.domain.AgentChatTurnStatus
import com.heymoa.agentchat.domain.ToolApproval
import com.heymoa.agentchat.domain.ToolApprovalDecision
import com.heymoa.agentchat.domain.ToolApprovalStatus
import com.heymoa.agentchat.domain.TurnFailureCode
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.fixture.Fixtures
import com.heymoa.support.fixture.ToolApprovalStore
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.jdbc.core.JdbcTemplate
import java.time.Instant

/**
 * APP-975. 채팅 턴과 도구 승인의 상태 전이는 로드 → 검사 → 저장이 아니라 조건부 UPDATE 의 `where` 절이 지킨다.
 * 조건 하나하나가 따로 먹는지를 레포지토리에서 직접 고정한다 — 서비스 시험은 성공 경로와 한두 조건만 지나간다.
 * 동작별로 어느 시험이 지키는지는 `docs/issues/APP-975-persistence-behavior-tests/plan.md` 의 표에 있다.
 */
class AgentChatPersistenceBehaviorIT(
    private val turns: AgentChatTurnRepository,
    private val approvals: ToolApprovalRepository,
    private val approvalStore: ToolApprovalStore,
    private val jdbc: JdbcTemplate,
    private val fixtures: Fixtures,
) : AbstractIntegrationTest() {
    private val now = Instant.now()

    private fun status(turnId: String) = requireNotNull(turns.findById(turnId)).status

    @Test
    fun `승인 대기가 아닌 턴은 재개되지 않고 끝난 턴을 되살리지 않는다`() {
        val (_, _, running) = fixtures.liveTurn()
        val (_, _, done) = fixtures.liveTurn()
        turns.settle(done, AgentChatTurnStatus.COMPLETED, null, now)
        val (_, _, waiting) = fixtures.liveTurn()
        turns.settle(waiting, AgentChatTurnStatus.WAITING_APPROVAL, null, now)

        assertThat(turns.resumeFromApproval(running, now)).isFalse()
        assertThat(turns.resumeFromApproval(done, now)).isFalse()
        assertThat(turns.resumeFromApproval(waiting, now)).isTrue()

        assertThat(status(running)).isEqualTo(AgentChatTurnStatus.IN_PROGRESS)
        assertThat(status(done)).isEqualTo(AgentChatTurnStatus.COMPLETED)
        assertThat(status(waiting)).isEqualTo(AgentChatTurnStatus.IN_PROGRESS)
    }

    @Test
    fun `승인 대기로 되돌리기는 실행 중인 턴에서만 되고 끝난 턴을 되살리지 않는다`() {
        val (_, _, running) = fixtures.liveTurn()
        val (_, _, done) = fixtures.liveTurn()
        turns.settle(done, AgentChatTurnStatus.CANCELLED, null, now)

        assertThat(turns.backToApproval(done, now)).isFalse()
        assertThat(turns.backToApproval(running, now)).isTrue()
        assertThat(turns.backToApproval(running, now)).isFalse()

        assertThat(status(done)).isEqualTo(AgentChatTurnStatus.CANCELLED)
        assertThat(status(running)).isEqualTo(AgentChatTurnStatus.WAITING_APPROVAL)
    }

    /** 워치독이 본 `updated_at` 과 토큰이 **각각** 하나라도 다르면 그사이 살아난 턴이라 못 굳힌다. */
    @Test
    fun `타임아웃 굳히기는 본 시각과 토큰이 각각 같을 때만 먹는다`() {
        val (_, _, withToken) = fixtures.liveTurn()
        turns.recordHeartbeatToken(withToken, TOKEN, requireNotNull(turns.findById(withToken)).updatedAt, now)
        val seen = requireNotNull(turns.findById(withToken)).updatedAt

        assertThat(turns.settleTimeoutIfCurrent(withToken, seen.minusSeconds(1), TOKEN, now)).isFalse()
        assertThat(turns.settleTimeoutIfCurrent(withToken, seen, "other-token", now)).isFalse()
        assertThat(turns.settleTimeoutIfCurrent(withToken, seen, null, now)).isFalse()
        assertThat(status(withToken)).isEqualTo(AgentChatTurnStatus.IN_PROGRESS)
        assertThat(turns.settleTimeoutIfCurrent(withToken, seen, TOKEN, now)).isTrue()
        assertThat(requireNotNull(turns.findById(withToken)).failureCode).isEqualTo(TurnFailureCode.TURN_TIMEOUT)
    }

    /** 토큰이 아직 없는 턴은 `null` 끼리 같다고 본다. SQL 의 `= null` 은 참이 아니라 별도 분기가 필요하다. */
    @Test
    fun `토큰이 없는 턴은 토큰 없이 본 것과만 같다고 본다`() {
        val (_, _, turnId) = fixtures.liveTurn()
        val seen = requireNotNull(turns.findById(turnId)).updatedAt

        assertThat(turns.settleTimeoutIfCurrent(turnId, seen, TOKEN, now)).isFalse()
        assertThat(turns.settleTimeoutIfCurrent(turnId, seen, null, now)).isTrue()
    }

    @Test
    fun `도구 승인 claim 과 되돌리기는 상태가 맞을 때만 먹고 확정된 승인을 되살리지 않는다`() {
        val approvalId = savePendingApproval()

        assertThat(approvals.releaseClaim(approvalId)).isFalse()
        assertThat(approvals.claimForResolution(approvalId, ToolApprovalDecision.APPROVED)).isTrue()
        assertThat(approvals.claimForResolution(approvalId, ToolApprovalDecision.APPROVED)).isFalse()
        assertThat(approvals.releaseClaim(approvalId)).isTrue()
        assertThat(approvalStatus(approvalId)).isEqualTo(ToolApprovalStatus.PENDING)

        jdbc.update("update agent_chat_approvals set status = 'APPROVED' where id = ?", approvalId)

        assertThat(approvals.claimForResolution(approvalId, ToolApprovalDecision.APPROVED)).isFalse()
        assertThat(approvals.releaseClaim(approvalId)).isFalse()
        assertThat(approvalStatus(approvalId)).isEqualTo(ToolApprovalStatus.APPROVED)
    }

    private fun approvalStatus(id: String) = requireNotNull(approvals.findById(id)).status

    private fun savePendingApproval(): String {
        val (f, chatId, turnId) = fixtures.liveTurn()
        return approvalStore.saveAndFlush(
            ToolApproval.create(
                APPROVAL_ID,
                chatId,
                turnId,
                f.userId,
                "linear.create_issue",
                "이슈를 만듭니다",
                """{"a":1}""",
            ),
        ).id
    }

    companion object {
        private const val TOKEN = "4eaa9020-4f62-4b1c-a5c9-fb83bdb72459"
        private const val APPROVAL_ID = "0K9GVJT2C4AP2"
    }
}
