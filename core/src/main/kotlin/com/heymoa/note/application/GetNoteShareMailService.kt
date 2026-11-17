package com.heymoa.note.application

import com.heymoa.note.application.dto.NoteShareMailResult
import com.heymoa.note.application.exception.NoteShareMailNotFoundException
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

@Service
class GetNoteShareMailService(
    private val noteAccessHandler: NoteAccessHandler,
    private val noteShareMailRepository: NoteShareMailRepository,
) {
    @Transactional(readOnly = true)
    operator fun invoke(userId: String, noteId: String, mailId: String): NoteShareMailResult {
        noteAccessHandler.requireNoteMember(userId, noteId)
        val mail = noteShareMailRepository.findById(mailId)
            ?.takeIf { it.noteId == noteId && it.requestedBy == userId }
            ?: throw NoteShareMailNotFoundException()
        return NoteShareMailResult.of(mail, noteShareMailRepository.findRecipients(mailId))
    }
}
