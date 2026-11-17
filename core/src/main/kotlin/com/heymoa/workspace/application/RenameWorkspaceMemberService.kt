package com.heymoa.workspace.application

import com.heymoa.workspace.application.dto.WorkspaceMemberProjection
import com.heymoa.workspace.application.exception.WorkspaceMemberNotFoundException
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

@Service
class RenameWorkspaceMemberService(
    private val workspaceMemberChangeHandler: WorkspaceMemberChangeHandler,
    private val workspaceAccessHandler: WorkspaceAccessHandler,
    private val workspaceMemberRepository: WorkspaceMemberRepository,
    private val workspaceMemberQueryDao: WorkspaceMemberQueryDao,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    @Transactional
    operator fun invoke(
        workspaceId: String,
        userId: String,
        targetUserId: String,
        displayName: String?,
    ): WorkspaceMemberProjection {
        workspaceMemberChangeHandler.lock(workspaceId)
        if (userId == targetUserId) {
            workspaceAccessHandler.requireMember(workspaceId, userId)
        } else {
            workspaceAccessHandler.requireAdmin(workspaceId, userId)
        }

        val target = workspaceMemberRepository.findByWorkspaceIdAndUserId(workspaceId, targetUserId)
            ?: throw WorkspaceMemberNotFoundException()
        target.rename(displayName)
        workspaceMemberRepository.save(target)

        log.info(
            "워크스페이스 멤버 표시 이름 변경 완료: workspaceId={}, userId={}, targetUserId={}, cleared={}",
            workspaceId,
            userId,
            targetUserId,
            target.displayName == null,
        )
        return requireNotNull(workspaceMemberQueryDao.findByWorkspaceIdAndUserId(workspaceId, targetUserId)) {
            "방금 저장한 멤버가 없습니다: targetUserId=$targetUserId"
        }
    }
}
