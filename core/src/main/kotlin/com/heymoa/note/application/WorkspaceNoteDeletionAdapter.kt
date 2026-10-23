package com.heymoa.note.application

import com.heymoa.workspace.application.WorkspaceNoteDeletionPort
import org.springframework.stereotype.Component

/** 워크스페이스 삭제의 노트 한 걸음(PRO-69, APP-1380). 사람 경로와 같은 연쇄를 권한 없이 탄다([NoteDeletionHandler.deleteBySystem]). */
@Component
class WorkspaceNoteDeletionAdapter(private val notes: NoteRepository, private val deletion: NoteDeletionHandler) :
    WorkspaceNoteDeletionPort {
    override fun nextNoteId(workspaceId: String): String? = notes.findFirstIdByWorkspaceId(workspaceId)

    override fun delete(noteId: String, requestedBy: String) {
        deletion.deleteBySystem(noteId, requestedBy)
    }
}
