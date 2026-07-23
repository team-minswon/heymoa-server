package com.heymoa.agentchat.infra.persistence

import com.heymoa.agentchat.domain.NoteSharedChatMessage
import org.springframework.data.jpa.repository.JpaRepository

interface NoteSharedChatMessageJpaRepository : JpaRepository<NoteSharedChatMessage, String>
