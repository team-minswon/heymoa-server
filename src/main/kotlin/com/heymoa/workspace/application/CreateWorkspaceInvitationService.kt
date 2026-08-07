package com.heymoa.workspace.application

import com.heymoa.notification.application.AppendNotificationHandler
import com.heymoa.user.application.UserRepository
import com.heymoa.workspace.application.dto.CreateWorkspaceInvitationCommand
import com.heymoa.workspace.application.dto.WorkspaceInvitationCreatedEvent
import com.heymoa.workspace.application.dto.WorkspaceInvitationResult
import com.heymoa.workspace.application.exception.AlreadyWorkspaceMemberException
import com.heymoa.workspace.application.exception.DuplicatePendingInvitationException
import com.heymoa.workspace.domain.WorkspaceInvitation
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
    private val workspaceRepository: WorkspaceRepository,
    private val workspaceMemberRepository: WorkspaceMemberRepository,
    private val workspaceInvitationRepository: WorkspaceInvitationRepository,
    private val appendNotificationHandler: AppendNotificationHandler,
    private val invitationTokenCodec: InvitationTokenCodec,
    private val eventPublisher: ApplicationEventPublisher,
    private val clock: Clock,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    @Transactional
    operator fun invoke(command: CreateWorkspaceInvitationCommand): WorkspaceInvitationResult {
        workspaceAccessHandler.requireAdmin(command.workspaceId, command.inviterUserId)

        // 저장 값은 엔티티가 정규화한다 — 여기서는 조회 키를 같은 규칙으로 맞춘다
        val email = WorkspaceInvitation.normalizeEmail(command.email)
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
        }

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
            // 동시 생성 경합이 PENDING 검사를 통과해도 uk_workspace_invitations_pending이 잡는다
            throw DuplicatePendingInvitationException(cause = e)
        }
        val invitationId = requireNotNull(invitation.id) { "저장된 초대 ID가 없습니다." }
        if (invitee != null) {
            appendNotificationHandler.appendWorkspaceInvitation(requireNotNull(invitee.id), invitationId)
        }

        val workspace = requireNotNull(workspaceRepository.findById(command.workspaceId)) { "워크스페이스가 없습니다." }
        val inviter = requireNotNull(userRepository.findById(command.inviterUserId)) { "초대자 정보가 없습니다." }
        eventPublisher.publishEvent(
            WorkspaceInvitationCreatedEvent(
                invitationId = invitationId,
                inviteeEmail = email,
                workspaceName = workspace.name,
                inviterName = inviter.name,
                token = issued.token,
                expiresAt = expiresAt,
            ),
        )

        log.info("워크스페이스 초대 생성: workspaceId={}, invitationId={}", command.workspaceId, invitationId)
        return WorkspaceInvitationResult.from(invitation)
    }

    companion object {
        private val EXPIRY: Duration = Duration.ofDays(1)
    }
}
