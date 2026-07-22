package com.heymoa.agentchat.infra.persistence

import com.heymoa.agentchat.domain.NoteSharedChat
import jakarta.persistence.LockModeType
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Lock
import org.springframework.data.jpa.repository.Query

interface NoteSharedChatJpaRepository : JpaRepository<NoteSharedChat, String> {
    fun findByNoteId(noteId: String): NoteSharedChat?

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select c from NoteSharedChat c where c.noteId = :noteId")
    fun findByNoteIdForUpdate(noteId: String): NoteSharedChat?

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select c from NoteSharedChat c where c.id = :id")
    fun findByIdForUpdate(id: String): NoteSharedChat?
}
