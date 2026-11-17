package com.heymoa.note.application

import com.heymoa.note.application.dto.NoteListCursor
import com.heymoa.note.application.dto.NoteListPage
import com.heymoa.note.application.dto.NoteParticipantProjection
import com.heymoa.note.application.dto.NoteTimingSnapshot
import com.heymoa.note.domain.MeetingStatus
import java.time.Instant

interface NoteQueryDao {
    fun findPageByProjectId(
        projectId: String,
        limit: Int? = null,
        after: NoteListCursor? = null,
        meetingStatus: MeetingStatus? = null,
    ): NoteListPage

    fun findPageByWorkspaceId(
        workspaceId: String,
        limit: Int? = null,
        after: NoteListCursor? = null,
        meetingStatus: MeetingStatus? = null,
    ): NoteListPage

    fun findTimingSnapshotByNoteId(noteId: String): NoteTimingSnapshot

    fun findTimingSnapshotsByNoteIds(noteIds: List<String>): Map<String, NoteTimingSnapshot>

    fun findParticipantsByNoteIds(
        noteIds: List<String>,
        participantIds: Collection<String>? = null,
    ): List<NoteParticipantProjection>
}
