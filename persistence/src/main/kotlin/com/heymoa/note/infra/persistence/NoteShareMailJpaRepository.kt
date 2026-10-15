package com.heymoa.note.infra.persistence

import jakarta.persistence.LockModeType
import org.springframework.data.domain.Pageable
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Lock
import org.springframework.data.jpa.repository.Query
import org.springframework.data.repository.query.Param

interface NoteShareMailJpaRepository : JpaRepository<NoteShareMailEntity, String> {
    fun findAllByNoteIdAndRequestedByOrderByIdDesc(
        noteId: String,
        requestedBy: String,
        pageable: Pageable,
    ): List<NoteShareMailEntity>
}

interface NoteShareMailRecipientJpaRepository : JpaRepository<NoteShareMailRecipientEntity, String> {
    fun findAllByMailIdOrderByIdAsc(mailId: String): List<NoteShareMailRecipientEntity>

    fun findAllByMailIdInOrderByIdAsc(mailIds: Collection<String>): List<NoteShareMailRecipientEntity>

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select r from NoteShareMailRecipientEntity r where r.id = :id")
    fun findByIdForUpdate(@Param("id") id: String): NoteShareMailRecipientEntity?

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select r from NoteShareMailRecipientEntity r where r.sesMessageId = :messageId")
    fun findBySesMessageIdForUpdate(@Param("messageId") messageId: String): NoteShareMailRecipientEntity?
}
