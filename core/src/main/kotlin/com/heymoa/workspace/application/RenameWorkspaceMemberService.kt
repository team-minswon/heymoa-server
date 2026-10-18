package com.heymoa.workspace.application

import com.heymoa.workspace.application.dto.WorkspaceMemberProjection
import com.heymoa.workspace.application.exception.WorkspaceMemberNotFoundException
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

/**
 * 멤버가 이 워크스페이스에서 보이는 이름을 고친다 (APP-1204). 본인은 자기 이름을, ADMIN 은 누구의 이름이든 고칩니다.
 * null 이나 빈 값이면 표시 이름을 지워 계정 이름으로 되돌립니다. 다른 사람 이름과 같아도 막지 않습니다(동명이인).
 *
 * 이름은 id 로 조인해 읽으므로 참석자·화자·담당·AI 입력에 곧바로 반영됩니다. 이미 만들어진 요약 본문은 그대로입니다.
 * 이름은 사람이 쓴 글이라 로그에 남기지 않습니다.
 */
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
        // 역할 변경·내보내기와 같은 락이다. 내보내기와 겹친 저장이 지워진 멤버십을 되살리지 않게 한다.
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
