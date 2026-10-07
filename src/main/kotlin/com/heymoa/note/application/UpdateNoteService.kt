package com.heymoa.note.application

import com.heymoa.note.application.dto.NoteResult
import com.heymoa.note.application.dto.UpdateNoteCommand
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

@Service
class UpdateNoteService(private val noteAccessHandler: NoteAccessHandler, private val notes: PatchNoteHandler) {
    @Transactional
    operator fun invoke(command: UpdateNoteCommand): NoteResult {
        val locked = noteAccessHandler.requireNoteWithProjectForUpdate(command.userId, command.noteId)
        return notes.rename(command.userId, locked, command.title)
    }
}
