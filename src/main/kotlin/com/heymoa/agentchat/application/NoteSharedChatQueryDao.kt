package com.heymoa.agentchat.application

import com.heymoa.agentchat.application.dto.NoteSharedChatMessageProjection

interface NoteSharedChatQueryDao {
    fun findMessagesByChatId(chatId: String): List<NoteSharedChatMessageProjection>
}
