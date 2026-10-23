package com.heymoa.workspace.application

import com.heymoa.workspace.application.event.WorkspaceMembershipEndedEvent
import com.heymoa.workspace.application.exception.WorkspaceNameMismatchException
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

/**
 * 관리자가 워크스페이스를 지운다(PRO-69, APP-1380). 현재 이름(앞뒤 공백만 걷고 정확히)을 입력해야 한다. 재로그인은 받지 않는다
 * (2026-10-23 사용자 결정). 확인이 끝나면 상태 기계([WorkspaceDeletionHandler])가 접근을 막고 비동기 삭제를 건다.
 */
@Service
class DeleteWorkspaceService(
    private val memberChange: WorkspaceMemberChangeHandler,
    private val access: WorkspaceAccessHandler,
    private val deletion: WorkspaceDeletionHandler,
) {
    @Transactional
    operator fun invoke(userId: String, workspaceId: String, confirmName: String) {
        val workspace = memberChange.lock(workspaceId)
        access.requireAdmin(workspaceId, userId)
        if (confirmName.trim() != workspace.name) throw WorkspaceNameMismatchException()
        deletion.begin(workspace, userId, WorkspaceMembershipEndedEvent.Cause.WORKSPACE_DELETED)
    }
}
