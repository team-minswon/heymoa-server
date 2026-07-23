package com.heymoa.agentchat.infra.persistence

import com.heymoa.agentchat.application.NoteSharedChatMessageRepository
import com.heymoa.agentchat.domain.NoteSharedChatMessage
import org.springframework.stereotype.Repository

@Repository
class NoteSharedChatMessageRepositoryImpl(private val jpaRepository: NoteSharedChatMessageJpaRepository) :
    NoteSharedChatMessageRepository {
    override fun save(message: NoteSharedChatMessage): NoteSharedChatMessage = jpaRepository.save(message)
}
