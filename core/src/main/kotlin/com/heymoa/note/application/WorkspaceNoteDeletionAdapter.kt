package com.heymoa.note.application

import com.heymoa.workspace.application.WorkspaceNoteDeletionPort
import org.springframework.stereotype.Component

@Component
class WorkspaceNoteDeletionAdapter(private val notes: NoteRepository, private val deletion: NoteDeletionHandler) :
    WorkspaceNoteDeletionPort {
    override fun nextNoteId(workspaceId: String): String? = notes.findFirstIdByWorkspaceId(workspaceId)

    override fun delete(noteId: String, requestedBy: String) {
        deletion.deleteBySystem(noteId, requestedBy)
    }
}
