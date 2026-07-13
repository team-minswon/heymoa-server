package com.heymoa.note.application

import com.heymoa.note.application.dto.NoteResult
import com.heymoa.note.application.dto.UpdateNoteCommand
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

@Service
class UpdateNoteService(private val noteAccessHandler: NoteAccessHandler) {
    @Transactional
    operator fun invoke(command: UpdateNoteCommand): NoteResult {
        val note = noteAccessHandler.requireNoteMemberForUpdate(command.userId, command.noteId)
        note.updateTitle(command.title)
        return NoteResult.from(note)
    }
}
