package com.heymoa.note.application

import com.heymoa.note.application.dto.CreateNoteCommand
import com.heymoa.note.application.dto.NoteResult
import com.heymoa.note.domain.Note
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

@Service
class CreateNoteService(
    private val noteAccessHandler: NoteAccessHandler,
    private val noteRepository: NoteRepository,
) {
    @Transactional
    operator fun invoke(command: CreateNoteCommand): NoteResult {
        noteAccessHandler.requireProjectMember(command.userId, command.projectId)
        return NoteResult.from(noteRepository.save(Note.create(command.projectId, command.title)))
    }
}
