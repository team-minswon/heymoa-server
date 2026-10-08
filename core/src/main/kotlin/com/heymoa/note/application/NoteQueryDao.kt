package com.heymoa.note.application

import com.heymoa.note.application.dto.NoteListProjection
import com.heymoa.note.application.dto.NoteParticipantProjection
import com.heymoa.note.application.dto.NoteTimingSnapshot

interface NoteQueryDao {
    fun findAllByProjectId(projectId: String): List<NoteListProjection>

    fun findAllByWorkspaceId(workspaceId: String): List<NoteListProjection>

    fun findTimingSnapshotByNoteId(noteId: String): NoteTimingSnapshot

    /** 여러 노트의 시각·녹음 길이를 목록과 같은 계산으로. 녹음 세션이 없는 노트는 결과에 없다 — [NoteTimingSnapshot.EMPTY] 다. */
    fun findTimingSnapshotsByNoteIds(noteIds: List<String>): Map<String, NoteTimingSnapshot>

    fun findParticipantsByNoteIds(noteIds: List<String>): List<NoteParticipantProjection>
}
