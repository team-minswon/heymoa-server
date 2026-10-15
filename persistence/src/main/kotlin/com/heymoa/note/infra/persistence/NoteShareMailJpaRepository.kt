package com.heymoa.note.infra.persistence

import jakarta.persistence.LockModeType
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Lock
import org.springframework.data.jpa.repository.Query
import org.springframework.data.repository.query.Param
import java.time.Instant

interface NoteShareMailJpaRepository : JpaRepository<NoteShareMailEntity, String> {
    fun countByRequestedByAndCreatedAtGreaterThanEqual(requestedBy: String, since: Instant): Long
}

interface NoteShareMailRecipientJpaRepository : JpaRepository<NoteShareMailRecipientEntity, String> {
    fun findAllByMailIdOrderByIdAsc(mailId: String): List<NoteShareMailRecipientEntity>

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select r from NoteShareMailRecipientEntity r where r.id = :id")
    fun findByIdForUpdate(@Param("id") id: String): NoteShareMailRecipientEntity?
}
