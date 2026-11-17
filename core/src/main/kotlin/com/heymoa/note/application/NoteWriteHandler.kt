package com.heymoa.note.application

import com.heymoa.note.domain.Note
import org.springframework.stereotype.Component

@Component
class NoteWriteHandler(private val notes: NoteRepository) {
    fun save(note: Note): Note = notes.save(note)

    fun saveAndRefresh(note: Note): Note = notes.saveAndRefresh(note)

    fun lockAllForShare(ids: Collection<String>): Set<String> = notes.lockAllForShare(ids)
}
