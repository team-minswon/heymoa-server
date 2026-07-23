package com.heymoa.agentchat.application

import com.heymoa.agentchat.domain.NoteSharedChatMessage

interface NoteSharedChatMessageRepository {
    fun save(message: NoteSharedChatMessage): NoteSharedChatMessage
}
