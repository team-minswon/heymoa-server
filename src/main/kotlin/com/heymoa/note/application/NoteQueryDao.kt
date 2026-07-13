package com.heymoa.note.application

import com.heymoa.note.application.dto.NoteProjection

interface NoteQueryDao {
    fun findAllByProjectId(projectId: String): List<NoteProjection>
}
