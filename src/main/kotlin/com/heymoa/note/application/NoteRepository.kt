package com.heymoa.note.application

import com.heymoa.note.domain.Note

interface NoteRepository {
    fun save(note: Note): Note

    fun findById(id: String): Note?

    fun findByIdForUpdate(id: String): Note?

    fun existsByProjectId(projectId: String): Boolean

    fun delete(note: Note)
}
