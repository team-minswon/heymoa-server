package com.heymoa.workspace.application

import com.heymoa.workspace.application.dto.WorkspaceGuestCursor
import com.heymoa.workspace.application.dto.WorkspaceGuestListPage
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

/**
 * 워크스페이스의 임시 참여자 목록.
 *
 * **멤버 누구나 볼 수 있습니다.** 참석자 필드와 화자 드롭다운이 후보를 세우려면 이 목록이
 * 필요하고, 그 이름들은 어차피 회의록에서 보입니다. 관리(연동·삭제)만 ADMIN입니다.
 *
 * [limit] 이 없으면 커서 뒤(커서도 없으면 처음부터)의 **전건**입니다. 후보를 전건에서 세우는 선택 상자가 쓰는
 * 호출이라 기본을 쪽으로 자르면 후보가 조용히 빠집니다(APP-1032).
 */
@Service
class GetWorkspaceGuestsService(
    private val workspaceAccessHandler: WorkspaceAccessHandler,
    private val workspaceGuestQueryDao: WorkspaceGuestQueryDao,
) {
    @Transactional(readOnly = true)
    operator fun invoke(
        workspaceId: String,
        userId: String,
        limit: Int? = null,
        afterDisplayName: String? = null,
        afterGuestId: String? = null,
    ): WorkspaceGuestListPage {
        workspaceAccessHandler.requireMember(workspaceId, userId)
        // 커서는 둘을 함께 받는다. 하나만 오면 처음부터다.
        val after = if (afterDisplayName != null && afterGuestId != null) {
            WorkspaceGuestCursor(afterDisplayName, afterGuestId)
        } else {
            null
        }
        return workspaceGuestQueryDao.findPageByWorkspaceId(workspaceId, limit, after)
    }
}
