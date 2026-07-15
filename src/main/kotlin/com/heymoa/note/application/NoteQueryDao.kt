package com.heymoa.note.application

import com.heymoa.note.application.dto.NoteListProjection

interface NoteQueryDao {
    fun findAllByProjectId(projectId: String): List<NoteListProjection>
}
