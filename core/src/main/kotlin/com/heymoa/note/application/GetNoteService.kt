package com.heymoa.note.application

import com.heymoa.note.application.dto.NoteResult
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

@Service
class GetNoteService(private val noteAccessHandler: NoteAccessHandler, private val details: NoteDetailHandler) {
    @Transactional(readOnly = true)
    operator fun invoke(userId: String, noteId: String): NoteResult {
        val (note, project) = noteAccessHandler.requireNoteWithProject(userId, noteId)
        return details.read(note, project)
    }
}
