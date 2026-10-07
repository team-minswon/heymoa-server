package com.heymoa.note.application

import com.heymoa.note.application.dto.NoteListProjection
import com.heymoa.workspace.application.WorkspaceAccessHandler
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

/**
 * 워크스페이스의 회의 목록.
 *
 * **`/internal/v1/workspaces/{id}/notes` 를 재사용하지 않는다.** 그쪽은 heymoa-ai 전용이고
 * **인증 주체가 아예 없다** — `workspaceId` 만 받아 그 워크스페이스의 노트를 전부 돌려준다.
 * 브라우저에 열면 워크스페이스 id 만으로 남의 회의 목록이 나온다. 겹치는 것은 조인 한 줄이고
 * 투영도 다르다.
 */
@Service
class GetWorkspaceNotesService(
    private val workspaceAccessHandler: WorkspaceAccessHandler,
    private val noteQueryDao: NoteQueryDao,
) {
    @Transactional(readOnly = true)
    operator fun invoke(userId: String, workspaceId: String): List<NoteListProjection> {
        workspaceAccessHandler.requireMember(workspaceId, userId)
        return noteQueryDao.findAllByWorkspaceId(workspaceId)
    }
}
