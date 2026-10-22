package com.heymoa.workspace.application

import com.heymoa.outbox.application.OutboxEventRepository
import com.heymoa.outbox.domain.OutboxEvent
import com.heymoa.shared.application.DbConstraint
import com.heymoa.shared.application.DbConstraint.Companion.violates
import com.heymoa.shared.application.afterCommit
import com.heymoa.shared.application.event.NotificationRequested
import com.heymoa.shared.infra.InvitationRateLimitProperties
import com.heymoa.user.application.UserRepository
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

        // 저장 값은 엔티티가 정규화한다 — 여기서는 조회 키를 같은 규칙으로 맞춘다
        val email = WorkspaceInvitation.normalizeEmail(command.email)
        requireWithinRateLimit(command.workspaceId, command.inviterUserId, email)
        // 미가입 이메일은 정상 경로다 — 유저 연결 없이 초대만 저장하고 이메일 링크로 합류한다
        val invitee = userRepository.findByEmail(email)
        if (invitee != null &&
            workspaceMemberRepository.findByWorkspaceIdAndUserId(
                command.workspaceId,
                requireNotNull(invitee.id) { "invitee ID가 없습니다." },
            ) != null
        ) {
            throw AlreadyWorkspaceMemberException()
        }

        val existing = workspaceInvitationRepository.findPendingForUpdate(command.workspaceId, email)
        if (existing != null) {
            // 만료된 PENDING을 밀어내지 않으면 부분 유니크 인덱스가 재초대를 영구히 막는다
            if (!existing.isExpired(clock.instant())) throw DuplicatePendingInvitationException()
            existing.expire()
            // Hibernate는 flush 때 INSERT를 UPDATE보다 먼저 실행한다 — 새 PENDING을 넣기 전에
            // EXPIRED 전이를 명시적으로 flush하지 않으면 옛 행이 아직 PENDING이라 유니크에 걸린다
            workspaceInvitationRepository.save(existing)
            afterCommit { metrics.expired() }
        }

        // 이 토큰은 버려진다 -- 링크에 실릴 토큰은 InvitationEmailConsumer 가 발송 직전에
        // 발급한다. 여기서 만드는 것은 token_digest 가 NOT NULL 이기 때문이다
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
            // 동시 생성 경합이 PENDING 검사를 통과해도 uk_workspace_invitations_pending이 잡는다.
            //
            // 그 제약이 아니면 다시 던진다 — 토큰 다이제스트 충돌을 「이미 보낸 초대」로 답하면
            // 토큰 생성 버그가 중복 초대로 위장한다.
            if (!e.violates(DbConstraint.WORKSPACE_INVITATION_PENDING)) throw e
            throw DuplicatePendingInvitationException(cause = e)
        }
        val invitationId = requireNotNull(invitation.id) { "저장된 초대 ID가 없습니다." }
        if (invitee != null) {
            // 알림 디스패처가 같은 트랜잭션에서 돈다 — 던지면 초대도 롤백된다. 표시용 값은 원인인 여기서 채운다(사람 이름은 없다)
            eventPublisher.publishEvent(
                NotificationRequested(
                    kind = NOTIFICATION_KIND,
                    recipientUserId = requireNotNull(invitee.id),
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

        // **같은 트랜잭션이다.** 초대가 커밋되면 발송 의도도 같이 커밋된다 -- 초대만 남고
        // 메일이 사라지는 창이 없다. 보내는 것은 poller 다
        outboxEventRepository.save(
            OutboxEvent.of(
                eventType = WorkspaceOutboxEvent.MEMBER_INVITED.name,
                // 직렬화 단위는 워크스페이스다. 지금 나가는 큐는 Standard 라 안 쓰이지만,
                // **비워 두면 FIFO 로 옮길 때 그 값을 어디서 가져올지 다시 정해야 한다**
                groupKey = command.workspaceId,
                aggregateId = invitationId,
                // 소비자는 aggregateId 만 읽는다. 같은 값을 두 곳에 넣지 않는다
                payload = emptyMap(),
                now = clock.instant(),
            ),
        )

        afterCommit { metrics.created() }
        log.info("워크스페이스 초대 생성 완료: workspaceId={}, invitationId={}", command.workspaceId, invitationId)
        return WorkspaceInvitationResult.from(invitation)
    }

    /**
     * 초대 하나가 메일 한 통이다. 부분 유니크 인덱스는 「동시에 PENDING 두 개」만 막아서 취소 → 재초대를 되풀이하면
     * 매번 새 메일이 나갔다. 상태를 가리지 않고 만든 수를 세므로 그 반복도 여기서 막힌다. 세 기준은
     * [InvitationRateLimitProperties] 가 정한다.
     *
     * 창의 시작은 주입한 [clock] 으로, `created_at` 은 JPA Auditing(시스템 시계)이 채운다. 지금은 둘 다 UTC 시스템
     * 시계라 같다 — 검사에서 [clock] 만 고정하면 창이 어긋난다.
     *
     * ponytail: 검사와 저장 사이에 잠금이 없어 동시에 들어온 요청 몇 개는 상한을 넘을 수 있다. 상한은 남용을 막는
     * 둑이지 정확한 쿼터가 아니라 그만큼은 받아들인다 — 정확해야 하면 주소별 advisory lock 을 건다
     */
    private fun requireWithinRateLimit(workspaceId: String, inviterUserId: String, email: String) {
        val since = clock.instant().minus(rateLimit.window)
        val byInviter = workspaceInvitationRepository.countCreatedByInviterSince(inviterUserId, since)
        val byInviterForInvitee =
            workspaceInvitationRepository.countCreatedByInviterForInviteeSince(inviterUserId, email, since)
        val forInvitee = workspaceInvitationRepository.countCreatedForInviteeSince(email, since)
        if (!rateLimit.isExceeded(byInviter, byInviterForInvitee, forInvitee)) return
        // 주소는 안 남긴다 — 누가 어디서 얼마나 보냈는지가 남용 추적에 필요한 전부다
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

        /** 알림 정책 표의 초대 종류 이름. 워크스페이스는 알림 도메인보다 아래 층이라 enum 을 import 하지 않는다. */
        private const val NOTIFICATION_KIND = "WORKSPACE_INVITATION"
    }
}
