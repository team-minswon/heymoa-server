package com.heymoa.note.application

import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

@Service
class DeleteNoteService(private val noteAccessHandler: NoteAccessHandler, private val deletion: NoteDeletionHandler) {
    @Transactional
    operator fun invoke(userId: String, noteId: String) {
        val locked = noteAccessHandler.requireNoteAdminForDeletion(userId, noteId)
        deletion.delete(locked, userId, reconnect = true)
    }
}
