package com.heymoa.note.application

import com.heymoa.note.application.dto.NoteListProjection
import com.heymoa.note.application.dto.NoteParticipantProjection
import com.heymoa.note.application.dto.NoteTimingSnapshot

interface NoteQueryDao {
    fun findAllByProjectId(projectId: String): List<NoteListProjection>

    fun findAllByWorkspaceId(workspaceId: String): List<NoteListProjection>

    fun findTimingSnapshotByNoteId(noteId: String): NoteTimingSnapshot

    fun findParticipantsByNoteIds(noteIds: List<String>): List<NoteParticipantProjection>
}
