package com.heymoa.note.application

import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

/**
 * 사람이 노트를 지운다. 회의 상태와 무관하고, 워크스페이스 관리자만 지운다(PRO-69, APP-1377). 연쇄는 [NoteDeletionHandler] 다.
 */
@Service
class DeleteNoteService(private val noteAccessHandler: NoteAccessHandler, private val deletion: NoteDeletionHandler) {
    @Transactional
    operator fun invoke(userId: String, noteId: String) {
        val locked = noteAccessHandler.requireNoteAdminForDeletion(userId, noteId)
        deletion.delete(locked, userId, reconnect = true)
    }
}
