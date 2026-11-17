package com.heymoa.auth.application

import com.heymoa.auth.application.exception.WithdrawalConfirmationMismatchException
import com.heymoa.outbox.application.OutboxEventRepository
import com.heymoa.outbox.domain.OutboxEvent
import com.heymoa.shared.application.ProductEvent
import com.heymoa.shared.application.ProductEventName
import com.heymoa.shared.application.ProductEvents
import com.heymoa.shared.application.afterCommit
import com.heymoa.shared.application.exception.RecordingInProgressException
import com.heymoa.shared.domain.SERVICE_ZONE
import com.heymoa.user.application.AccountDeletionReasonRepository
import com.heymoa.user.application.UserRepository
import com.heymoa.user.application.exception.UserNotFoundException
import com.heymoa.user.domain.AccountDeletionReasonCode
import com.heymoa.user.domain.UserOutboxEvent
import com.heymoa.workspace.application.AccountDeletionPlanHandler
import com.heymoa.workspace.application.WithdrawFromWorkspaceHandler
import com.heymoa.workspace.application.WorkspaceDeletionStorePort
import com.heymoa.workspace.application.WorkspaceInvitationRepository
import com.heymoa.workspace.application.WorkspaceMemberChangeHandler
import com.heymoa.workspace.application.WorkspaceMemberRepository
import com.heymoa.workspace.application.dto.AccountDeletionAction
import com.heymoa.workspace.application.dto.WorkspaceWithdrawalDecision
import com.heymoa.workspace.application.exception.DeletionPlanChangedException
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import org.springframework.transaction.interceptor.TransactionAspectSupport
import java.time.Clock
import java.time.Instant
import java.time.temporal.ChronoUnit

@Service
class WithdrawAccountService(
    private val users: UserRepository,
    private val plans: AccountDeletionPlanHandler,
    private val memberChange: WorkspaceMemberChangeHandler,
    private val members: WorkspaceMemberRepository,
    private val withdraw: WithdrawFromWorkspaceHandler,
    private val store: WorkspaceDeletionStorePort,
    private val invitations: WorkspaceInvitationRepository,
    private val sessions: SessionRepository,
    private val desktopFlows: DesktopAuthFlowRepository,
    private val accounts: AccountRepository,
    private val reasons: AccountDeletionReasonRepository,
    private val outbox: OutboxEventRepository,
    private val revocation: UserAccessRevocationPort,
    private val productEvents: ProductEvents,
    private val clock: Clock,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    @Transactional
    operator fun invoke(command: Command) {
        val userId = command.userId
        if (command.confirmation.trim() != CONFIRMATION) throw WithdrawalConfirmationMismatchException()
        val user = users.findById(userId) ?: throw UserNotFoundException()
        if (user.isDeleted) return

        val outcomes = settleWorkspaces(userId, command.decisions) ?: return
        if (store.hasOpenRecordingBy(userId)) throw RecordingInProgressException()

        val now = clock.instant()
        if (!users.markDeleted(userId, now)) {
            TransactionAspectSupport.currentTransactionStatus().setRollbackOnly()
            return
        }
        revokeAccess(userId, user.email, now)
        val days = accountAgeDays(user.createdAt, now)
        val reason = command.reasonCode
        reasons.record(
            reason,
            command.reasonDetail?.trim()?.takeIf { it.isNotEmpty() },
            now.atZone(SERVICE_ZONE).toLocalDate(),
            days,
        )
        outbox.save(
            OutboxEvent.of(
                eventType = UserOutboxEvent.USER_DELETED.name,
                aggregateId = userId,
                payload = mapOf("userId" to userId, "deletedAt" to now.toString()),
                now = now,
            ),
        )
        productEvents.record(
            ProductEvent(
                ProductEventName.ACCOUNT_DELETED,
                userId,
                properties = buildMap {
                    put("days_since_signup", days)
                    reason?.let { put("reason", it.name.lowercase()) }
                },
            ),
        )
        afterCommit { revocation.revoke(userId) }
        // 운영 알림 규칙(Grafana → Slack)이 `|= "회원 탈퇴 완료"` 로 읽습니다. 이름·이메일·사유 자유 입력은 싣지 않고 유무만 싣습니다
        log.info(
            "회원 탈퇴 완료: userId={}, reasonCode={}, accountAgeDays={}, deletedWorkspaces={}, leftWorkspaces={}, " +
                "transferredWorkspaces={}, hasDetail={}",
            userId,
            reason,
            days,
            outcomes.count { it == AccountDeletionAction.DELETE },
            outcomes.count { it == AccountDeletionAction.LEAVE },
            outcomes.count { it == AccountDeletionAction.TRANSFER_OR_DELETE },
            !command.reasonDetail.isNullOrBlank(),
        )
    }

    private fun settleWorkspaces(userId: String, decisions: Map<String, Decision>): List<AccountDeletionAction>? {
        val locked = plans.plan(userId).map { it.workspaceId }.sorted().associateWith { memberChange.lock(it) }
        if (!users.isActive(userId)) return null
        val current = plans.plan(userId).associateBy { it.workspaceId }
        if (!locked.keys.containsAll(current.keys)) throw DeletionPlanChangedException()
        if (decisions.keys.any { it !in current && locked[it]?.isDeleting != true }) {
            throw DeletionPlanChangedException()
        }
        val outcomes = current.values.map { item ->
            val decision = decisions[item.workspaceId]
            withdraw.apply(
                locked.getValue(item.workspaceId),
                userId,
                item,
                decision?.decision,
                decision?.successorUserId,
            )
        }
        members.flush()
        return outcomes
    }

    private fun revokeAccess(userId: String, email: String, now: Instant) {
        invitations.expireAndForgetInvitee(userId, email, now)
        sessions.revokeAllByUserId(userId, now)
        desktopFlows.deleteByUserId(userId)
        accounts.deleteByUserId(userId)
    }

    private fun accountAgeDays(createdAt: Instant?, now: Instant): Int = createdAt
        ?.let { ChronoUnit.DAYS.between(it.atZone(SERVICE_ZONE), now.atZone(SERVICE_ZONE)).toInt() }
        ?.coerceAtLeast(0) ?: 0

    data class Decision(val decision: WorkspaceWithdrawalDecision, val successorUserId: String?)

    data class Command(
        val userId: String,
        val confirmation: String,
        val decisions: Map<String, Decision>,
        val reasonCode: AccountDeletionReasonCode?,
        val reasonDetail: String?,
    ) {
        override fun toString() = "Command(userId=$userId, decisions=$decisions, reasonCode=$reasonCode)"
    }

    companion object {
        const val CONFIRMATION = "회원 탈퇴"
    }
}
