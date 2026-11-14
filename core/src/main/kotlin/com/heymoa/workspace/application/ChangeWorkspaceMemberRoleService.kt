package com.heymoa.workspace.application

import com.heymoa.shared.application.UserEventHints
import com.heymoa.shared.domain.UserEventHint
import com.heymoa.workspace.application.event.WorkspaceMemberRoleChangedEvent
import com.heymoa.workspace.application.exception.WorkspaceMemberNotFoundException
import com.heymoa.workspace.domain.WorkspaceMemberRole
import org.slf4j.LoggerFactory
import org.springframework.context.ApplicationEventPublisher
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

@Service
class ChangeWorkspaceMemberRoleService(
    private val workspaceMemberChangeHandler: WorkspaceMemberChangeHandler,
    private val workspaceAccessHandler: WorkspaceAccessHandler,
    private val workspaceMemberRepository: WorkspaceMemberRepository,
    private val hints: UserEventHints,
    private val events: ApplicationEventPublisher,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    @Transactional
    operator fun invoke(workspaceId: String, actorUserId: String, targetUserId: String, role: WorkspaceMemberRole) {
        // 락이 권한 검사보다 먼저다 — 검사와 변경 사이가 벌어지면 막으려던 레이스가 열린다
        workspaceMemberChangeHandler.lock(workspaceId)
        workspaceAccessHandler.requireAdmin(workspaceId, actorUserId)

        val target = workspaceMemberRepository.findByWorkspaceIdAndUserId(workspaceId, targetUserId)
            ?: throw WorkspaceMemberNotFoundException()
        if (target.role == role) {
            log.debug(
                "워크스페이스 멤버 역할 변경 건너뜀: workspaceId={}, userId={}, targetUserId={}, role={}, reason=already_same_role",
                workspaceId,
                actorUserId,
                targetUserId,
                role,
            )
            return
        }

        if (role == WorkspaceMemberRole.MEMBER) {
            workspaceMemberChangeHandler.requireAdminRemains(target)
        }
        val previousRole = target.role
        target.changeRole(role)
        workspaceMemberRepository.save(target)
        events.publishEvent(WorkspaceMemberRoleChangedEvent(workspaceId, targetUserId, previousRole, role))
        hints.publishAfterCommit(UserEventHint.MembershipChanged(targetUserId, workspaceId))
        log.info(
            "워크스페이스 멤버 역할 변경 완료: workspaceId={}, userId={}, targetUserId={}, role={}",
            workspaceId,
            actorUserId,
            targetUserId,
            role,
        )
    }
}
