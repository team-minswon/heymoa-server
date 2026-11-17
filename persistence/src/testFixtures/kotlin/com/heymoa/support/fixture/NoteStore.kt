package com.heymoa.support.fixture

import com.heymoa.note.application.NoteRepository
import com.heymoa.note.domain.Note
import com.heymoa.note.infra.persistence.NoteJpaRepository
import org.springframework.stereotype.Component
import java.util.Optional

@Component
class NoteStore(private val noteRepository: NoteRepository, private val noteJpaRepository: NoteJpaRepository) {
    fun save(note: Note): Note = noteRepository.save(note)

    fun saveAndFlush(note: Note): Note = noteRepository.save(note).also { noteJpaRepository.flush() }

    fun findById(id: String): Optional<Note> = Optional.ofNullable(noteRepository.findById(id))

    fun findByIdForUpdate(id: String): Note? = noteRepository.findByIdForUpdate(id)

    fun existsById(id: String): Boolean = noteJpaRepository.existsById(id)

    fun deleteById(id: String) = noteJpaRepository.deleteById(id)

    fun delete(note: Note) = noteRepository.delete(note)

    fun flush() = noteJpaRepository.flush()
}
