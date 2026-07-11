package com.heymoa.note.infra.persistence

import com.heymoa.note.application.NoteRepository
import com.heymoa.note.domain.Note
import org.springframework.data.repository.findByIdOrNull
import org.springframework.stereotype.Repository

@Repository
class NoteRepositoryImpl(private val noteJpaRepository: NoteJpaRepository) : NoteRepository {
    override fun findById(id: String): Note? = noteJpaRepository.findByIdOrNull(id)
}
