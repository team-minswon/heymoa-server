package com.heymoa.agentchat.infra.persistence

import com.heymoa.agentchat.application.NoteSharedChatRepository
import com.heymoa.agentchat.domain.NoteSharedChat
import org.springframework.data.repository.findByIdOrNull
import org.springframework.stereotype.Repository

@Repository
class NoteSharedChatRepositoryImpl(private val jpaRepository: NoteSharedChatJpaRepository) : NoteSharedChatRepository {
    override fun save(chat: NoteSharedChat): NoteSharedChat = jpaRepository.save(chat)

    override fun findById(id: String): NoteSharedChat? = jpaRepository.findByIdOrNull(id)

    override fun findByNoteId(noteId: String): NoteSharedChat? = jpaRepository.findByNoteId(noteId)

    override fun findByNoteIdForUpdate(noteId: String): NoteSharedChat? = jpaRepository.findByNoteIdForUpdate(noteId)

    override fun findByIdForUpdate(id: String): NoteSharedChat? = jpaRepository.findByIdForUpdate(id)
}
