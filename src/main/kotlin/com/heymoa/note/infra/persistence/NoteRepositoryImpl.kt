package com.heymoa.note.infra.persistence

import com.heymoa.note.application.NoteRepository
import com.heymoa.note.domain.Note
import jakarta.persistence.EntityManager
import org.springframework.data.repository.findByIdOrNull
import org.springframework.stereotype.Repository

@Repository
class NoteRepositoryImpl(private val noteJpaRepository: NoteJpaRepository, private val entityManager: EntityManager) :
    NoteRepository {
    override fun save(note: Note): Note = noteJpaRepository.save(note)

    override fun findById(id: String): Note? = noteJpaRepository.findByIdOrNull(id)

    override fun findByIdForUpdate(id: String): Note? = noteJpaRepository.findByIdForUpdate(id)

    override fun findAllByIdInForUpdate(ids: Collection<String>): List<Note> =
        if (ids.isEmpty()) emptyList() else noteJpaRepository.findAllByIdInForUpdate(ids)

    override fun existsByProjectId(projectId: String): Boolean = noteJpaRepository.existsByProjectId(projectId)

    override fun delete(note: Note) = noteJpaRepository.delete(note)

    override fun flush() = noteJpaRepository.flush()

    override fun refresh(note: Note) = entityManager.refresh(note)
}
