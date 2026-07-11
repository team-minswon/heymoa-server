package com.heymoa.note.application

import com.heymoa.note.domain.Note

interface NoteRepository {
    fun findById(id: String): Note?
}
