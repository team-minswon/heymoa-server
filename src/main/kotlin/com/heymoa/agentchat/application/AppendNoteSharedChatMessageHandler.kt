package com.heymoa.agentchat.application

import com.heymoa.agentchat.domain.NoteSharedChatMessage
import com.heymoa.agentchat.domain.NoteSharedChatMessageRole
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Transactional

/** 표시용 메시지 tee 저장. relay는 트랜잭션 메서드가 아니므로(AppendAgentChatMessageHandler와 동일하게) 기본 전파로 충분하다. */
@Component
class AppendNoteSharedChatMessageHandler(private val noteSharedChatMessageRepository: NoteSharedChatMessageRepository) {
    @Transactional
    fun append(chatId: String, role: NoteSharedChatMessageRole, authorUserId: String?, content: String) {
        noteSharedChatMessageRepository.save(NoteSharedChatMessage.create(chatId, role, authorUserId, content))
    }
}
