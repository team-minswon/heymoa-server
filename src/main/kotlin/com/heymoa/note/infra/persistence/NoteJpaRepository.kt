package com.heymoa.note.infra.persistence

import com.heymoa.note.domain.Note
import jakarta.persistence.LockModeType
import org.springframework.data.jpa.repository.Lock
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Query

interface NoteJpaRepository : JpaRepository<Note, String> {
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select n from Note n where n.id = :id")
    fun findByIdForUpdate(id: String): Note?

    fun existsByProjectId(projectId: String): Boolean
}
