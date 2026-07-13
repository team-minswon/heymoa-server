package com.heymoa.note.application

import com.heymoa.note.application.dto.NoteResult
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

@Service
class GetNoteService(private val noteAccessHandler: NoteAccessHandler) {
    @Transactional(readOnly = true)
    operator fun invoke(userId: String, noteId: String): NoteResult =
        NoteResult.from(noteAccessHandler.requireNoteMember(userId, noteId))
}
