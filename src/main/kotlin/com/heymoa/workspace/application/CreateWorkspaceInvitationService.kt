package com.heymoa.workspace.application

import com.heymoa.notification.application.AppendNotificationHandler
import com.heymoa.user.application.UserRepository
import com.heymoa.workspace.application.dto.CreateWorkspaceInvitationCommand
import com.heymoa.workspace.application.dto.WorkspaceInvitationResult
import com.heymoa.workspace.application.exception.AlreadyWorkspaceMemberException
import com.heymoa.workspace.application.exception.DuplicatePendingInvitationException
import com.heymoa.workspace.application.exception.InviteeNotFoundException
import com.heymoa.workspace.domain.WorkspaceInvitation
import org.slf4j.LoggerFactory
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

@Service
class CreateWorkspaceInvitationService(
    private val workspaceAccessHandler: WorkspaceAccessHandler,
    private val userRepository: UserRepository,
    private val workspaceMemberRepository: WorkspaceMemberRepository,
    private val workspaceInvitationRepository: WorkspaceInvitationRepository,
    private val appendNotificationHandler: AppendNotificationHandler,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    @Transactional
    operator fun invoke(command: CreateWorkspaceInvitationCommand): WorkspaceInvitationResult {
        workspaceAccessHandler.requireAdmin(command.workspaceId, command.inviterUserId)

        val invitee = userRepository.findByEmail(command.email) ?: throw InviteeNotFoundException()
        val inviteeId = requireNotNull(invitee.id) { "invitee ID가 없습니다." }

        if (workspaceMemberRepository.findByWorkspaceIdAndUserId(command.workspaceId, inviteeId) != null) {
            throw AlreadyWorkspaceMemberException()
        }
        if (workspaceInvitationRepository.existsPending(command.workspaceId, inviteeId)) {
            throw DuplicatePendingInvitationException()
        }

        val invitation = try {
            workspaceInvitationRepository.save(
                WorkspaceInvitation.create(
                    workspaceId = command.workspaceId,
                    inviterUserId = command.inviterUserId,
                    inviteeUserId = inviteeId,
                    role = command.role,
                ),
            )
        } catch (e: DataIntegrityViolationException) {
            // 동시 생성 경합이 existsPending 검사를 통과해도 uk_workspace_invitations_pending이 잡는다
            throw DuplicatePendingInvitationException(cause = e)
        }
        val invitationId = requireNotNull(invitation.id) { "저장된 초대 ID가 없습니다." }
        appendNotificationHandler.appendWorkspaceInvitation(inviteeId, invitationId)

        log.info("워크스페이스 초대 생성: workspaceId={}, invitationId={}", command.workspaceId, invitationId)
        return WorkspaceInvitationResult.from(invitation)
    }
}
