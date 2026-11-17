package com.heymoa.workspace.application

import com.heymoa.outbox.application.OutboxEventRepository
import com.heymoa.outbox.domain.OutboxEvent
import com.heymoa.shared.application.DbConstraint
import com.heymoa.shared.application.DbConstraint.Companion.violates
import com.heymoa.shared.application.afterCommit
import com.heymoa.shared.application.event.NotificationRequested
import com.heymoa.shared.infra.InvitationRateLimitProperties
import com.heymoa.user.application.UserRepository
import com.heymoa.user.domain.User
import com.heymoa.workspace.application.dto.CreateWorkspaceInvitationCommand
import com.heymoa.workspace.application.dto.WorkspaceInvitationResult
import com.heymoa.workspace.application.exception.AlreadyWorkspaceMemberException
import com.heymoa.workspace.application.exception.DuplicatePendingInvitationException
import com.heymoa.workspace.application.exception.InvitationRateLimitedException
import com.heymoa.workspace.domain.WorkspaceInvitation
import com.heymoa.workspace.domain.WorkspaceOutboxEvent
import org.slf4j.LoggerFactory
import org.springframework.context.ApplicationEventPublisher
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.Duration

@Service
class CreateWorkspaceInvitationService(
    private val workspaceAccessHandler: WorkspaceAccessHandler,
    private val userRepository: UserRepository,
    private val workspaceMemberRepository: WorkspaceMemberRepository,
    private val workspaceInvitationRepository: WorkspaceInvitationRepository,
    private val workspaceRepository: WorkspaceRepository,
    private val eventPublisher: ApplicationEventPublisher,
    private val invitationTokenCodec: InvitationTokenCodec,
    private val outboxEventRepository: OutboxEventRepository,
    private val rateLimit: InvitationRateLimitProperties,
    private val metrics: WorkspaceInvitationMetrics,
    private val clock: Clock,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    @Transactional
    operator fun invoke(command: CreateWorkspaceInvitationCommand): WorkspaceInvitationResult {
        workspaceAccessHandler.requireAdmin(command.workspaceId, command.inviterUserId)

        val email = WorkspaceInvitation.normalizeEmail(command.email)
        requireWithinRateLimit(command.workspaceId, command.inviterUserId, email)
        val invitee = userRepository.findByEmail(email)
        requireNotMember(command.workspaceId, invitee)

        expireStalePending(command.workspaceId, email)

        val issued = invitationTokenCodec.issue()
        val expiresAt = clock.instant().plus(EXPIRY)
        val invitation = try {
            workspaceInvitationRepository.save(
                WorkspaceInvitation.create(
                    workspaceId = command.workspaceId,
                    inviterUserId = command.inviterUserId,
                    inviteeUserId = invitee?.id,
                    inviteeEmail = email,
                    tokenDigest = issued.digest,
                    expiresAt = expiresAt,
                    role = command.role,
                ),
            )
        } catch (e: DataIntegrityViolationException) {
            if (!e.violates(DbConstraint.WORKSPACE_INVITATION_PENDING)) throw e
            throw DuplicatePendingInvitationException(cause = e)
        }
        val invitationId = requireNotNull(invitation.id) { "저장된 초대 ID가 없습니다." }
        if (invitee != null) notifyInvitee(command, requireNotNull(invitee.id), invitationId)

        outboxEventRepository.save(
            OutboxEvent.of(
                eventType = WorkspaceOutboxEvent.MEMBER_INVITED.name,
                groupKey = command.workspaceId,
                aggregateId = invitationId,
                payload = emptyMap(),
                now = clock.instant(),
            ),
        )

        afterCommit { metrics.created() }
        log.info("워크스페이스 초대 생성 완료: workspaceId={}, invitationId={}", command.workspaceId, invitationId)
        return WorkspaceInvitationResult.from(invitation)
    }

    private fun requireNotMember(workspaceId: String, invitee: User?) {
        if (invitee != null &&
            workspaceMemberRepository.findByWorkspaceIdAndUserId(
                workspaceId,
                requireNotNull(invitee.id) { "invitee ID가 없습니다." },
            ) != null
        ) {
            throw AlreadyWorkspaceMemberException()
        }
    }

    private fun expireStalePending(workspaceId: String, email: String) {
        val existing = workspaceInvitationRepository.findPendingForUpdate(workspaceId, email)
        if (existing != null) {
            if (!existing.isExpired(clock.instant())) throw DuplicatePendingInvitationException()
            existing.expire()
            // Hibernate는 flush 때 INSERT를 UPDATE보다 먼저 실행합니다. EXPIRED 전이를 먼저 flush하지 않으면
            // 옛 행이 아직 PENDING이라 유니크에 걸립니다
            workspaceInvitationRepository.save(existing)
            afterCommit { metrics.expired() }
        }
    }

    private fun notifyInvitee(command: CreateWorkspaceInvitationCommand, inviteeUserId: String, invitationId: String) {
        eventPublisher.publishEvent(
            NotificationRequested(
                kind = NOTIFICATION_KIND,
                recipientUserId = inviteeUserId,
                resourceId = invitationId,
                payload = mapOf(
                    "invitationId" to invitationId,
                    "workspaceId" to command.workspaceId,
                    "workspaceName" to workspaceRepository.findById(command.workspaceId)?.name,
                    "inviterUserId" to command.inviterUserId,
                ),
                workspaceId = command.workspaceId,
            ),
        )
    }

    /** `created_at` 은 JPA Auditing(시스템 시계)이 채웁니다. 검사에서 [clock] 만 고정하면 창이 어긋납니다. */
    private fun requireWithinRateLimit(workspaceId: String, inviterUserId: String, email: String) {
        val since = clock.instant().minus(rateLimit.window)
        val byInviter = workspaceInvitationRepository.countCreatedByInviterSince(inviterUserId, since)
        val byInviterForInvitee =
            workspaceInvitationRepository.countCreatedByInviterForInviteeSince(inviterUserId, email, since)
        val forInvitee = workspaceInvitationRepository.countCreatedForInviteeSince(email, since)
        if (!rateLimit.isExceeded(byInviter, byInviterForInvitee, forInvitee)) return
        log.warn(
            "초대 발송 상한 거절: workspaceId={}, userId={}, byInviter={}, byInviterForInvitee={}, forInvitee={}",
            workspaceId,
            inviterUserId,
            byInviter,
            byInviterForInvitee,
            forInvitee,
        )
        throw InvitationRateLimitedException()
    }

    companion object {
        private val EXPIRY: Duration = Duration.ofDays(1)

        private const val NOTIFICATION_KIND = "WORKSPACE_INVITATION"
    }
}
