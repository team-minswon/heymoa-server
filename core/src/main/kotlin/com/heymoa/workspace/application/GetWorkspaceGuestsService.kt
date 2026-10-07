package com.heymoa.workspace.application

import com.heymoa.workspace.application.dto.WorkspaceGuestProjection
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

/**
 * 워크스페이스의 임시 참여자 목록.
 *
 * **멤버 누구나 볼 수 있습니다.** 참석자 필드와 화자 드롭다운이 후보를 세우려면 이 목록이
 * 필요하고, 그 이름들은 어차피 회의록에서 보입니다. 관리(연동·삭제)만 ADMIN입니다.
 */
@Service
class GetWorkspaceGuestsService(
    private val workspaceAccessHandler: WorkspaceAccessHandler,
    private val workspaceGuestQueryDao: WorkspaceGuestQueryDao,
) {
    @Transactional(readOnly = true)
    operator fun invoke(workspaceId: String, userId: String): List<WorkspaceGuestProjection> {
        workspaceAccessHandler.requireMember(workspaceId, userId)
        return workspaceGuestQueryDao.findAllByWorkspaceId(workspaceId)
    }
}
