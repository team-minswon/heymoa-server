package com.heymoa.note.application

import com.heymoa.note.domain.Note
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

@Service
class GetNoteService(private val noteRepository: NoteRepository) {
    @Transactional(readOnly = true)
    operator fun invoke(id: String): Note? = noteRepository.findById(id)
}
