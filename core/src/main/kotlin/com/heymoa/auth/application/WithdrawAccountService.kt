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
import java.time.temporal.ChronoUnit

/**
 * 계정 탈퇴(PRO-69, APP-1381). 유예 없이 즉시이고 한 트랜잭션이다 — 실패하면 아무것도 바뀌지 않는다.
 *
 * 1. 「회원 탈퇴」 문구를 검사한다(재로그인은 받지 않는다 — 2026-10-23 사용자 결정)
 * 2. 내가 속한 워크스페이스를 id 순으로 잠그고, 락 아래에서 처리 목록을 다시 계산해 화면이 보낸 선택과 맞댄다(공동 관리자 동시 탈퇴·
 *    승계 대상 이탈은 여기서 [DeletionPlanChangedException]). 워크스페이스마다 나가기·넘기기·삭제(상태 기계)를 한다
 * 3. 그 뒤 내가 연 녹음이 열려 있으면 거절한다 — 멤버 행 DELETE 가 진행 중이던 녹음 시작을 기다렸으므로 그것도 보인다
 * 4. 나에게 온 대기 초대를 만료시키고, 세션을 모두 폐기하고, 데스크톱 인증 흐름·로그인 수단을 지우고, 이메일을 자리표시로 바꾸고
 *    사진을 지우고 탈퇴 시각을 적는다(이름은 남긴다). 사유는 사용자와 떼어 통계 표에 남기고 `USER_DELETED` 를 쓴다
 * 5. 커밋 뒤 모든 인스턴스에서 접근을 끊고(토큰 판정·SSE·WebSocket), PostHog `account_deleted` 를 보낸다
 *
 * 같은 탈퇴가 두 번 오면(두 번 누름·재시도) 늦은 쪽은 아무것도 바꾸지 않고 성공한다(APP-1420). 이미 탈퇴했거나, 워크스페이스 락을
 * 기다린 사이 앞선 탈퇴가 커밋됐거나, 탈퇴 표시가 0행이면 그렇다.
 */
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

        val locked = plans.plan(userId).map { it.workspaceId }.sorted().associateWith { memberChange.lock(it) }
        if (!users.isActive(userId)) return
        val current = plans.plan(userId).associateBy { it.workspaceId }
        // 잠그는 사이 새로 들어간 워크스페이스가 있으면 화면이 본 목록이 아니다. 그사이 다른 경로(관리자 삭제)가 삭제를 시작해 목록에서
        // 빠진 워크스페이스는 이미 지워지는 중이라 성공으로 본다(같은 워크스페이스를 두 경로가 따로 지우지 않는다)
        if (!locked.keys.containsAll(current.keys)) throw DeletionPlanChangedException()
        if (command.decisions.keys.any { it !in current && locked[it]?.isDeleting != true }) {
            throw DeletionPlanChangedException()
        }
        val outcomes = current.values.map { item ->
            val decision = command.decisions[item.workspaceId]
            withdraw.apply(
                locked.getValue(item.workspaceId),
                userId,
                item,
                decision?.decision,
                decision?.successorUserId,
            )
        }
        members.flush()
        if (store.hasOpenRecordingBy(userId)) throw RecordingInProgressException()

        val now = clock.instant()
        if (!users.markDeleted(userId, now)) {
            // 워크스페이스가 없어 락 없이 앞선 탈퇴와 겹쳤다. 앞에서 바꾼 것을 되돌리고 성공으로 끝낸다
            TransactionAspectSupport.currentTransactionStatus().setRollbackOnly()
            return
        }
        invitations.expireAndForgetInvitee(userId, user.email, now)
        sessions.revokeAllByUserId(userId, now)
        desktopFlows.deleteByUserId(userId)
        accounts.deleteByUserId(userId)
        val days = user.createdAt
            ?.let { ChronoUnit.DAYS.between(it.atZone(SERVICE_ZONE), now.atZone(SERVICE_ZONE)).toInt() }
            ?.coerceAtLeast(0) ?: 0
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
        // 운영 알림 규칙(Grafana → Slack)이 `|= "회원 탈퇴 완료"` 로 읽는다(APP-1405). 이름·이메일·사유 자유 입력은 싣지 않고 유무만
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

    data class Decision(val decision: WorkspaceWithdrawalDecision, val successorUserId: String?)

    data class Command(
        val userId: String,
        val confirmation: String,
        val decisions: Map<String, Decision>,
        val reasonCode: AccountDeletionReasonCode?,
        val reasonDetail: String?,
    ) {
        /** 자유 입력이 로그·예외 메시지로 새지 않게 문자열 표현에서 뺀다. */
        override fun toString() = "Command(userId=$userId, decisions=$decisions, reasonCode=$reasonCode)"
    }

    companion object {
        const val CONFIRMATION = "회원 탈퇴"
    }
}
