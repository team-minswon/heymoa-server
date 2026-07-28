package com.heymoa.note.application

import com.heymoa.note.application.dto.NoteListProjection
import java.time.Instant

interface NoteQueryDao {
    fun findAllByProjectId(projectId: String): List<NoteListProjection>

    fun findMeetingStartedAtByNoteId(noteId: String): Instant?
}
