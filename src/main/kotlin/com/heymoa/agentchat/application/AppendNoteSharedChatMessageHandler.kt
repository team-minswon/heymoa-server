package com.heymoa.agentchat.application

import com.heymoa.agentchat.domain.NoteSharedChatMessage
import com.heymoa.agentchat.domain.NoteSharedChatMessageRole
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional

/** 표시용 메시지 tee 저장. relay가 트랜잭션 밖(스트리밍 도중)에 호출하므로 REQUIRES_NEW로 커밋을 독립시킨다. */
@Component
class AppendNoteSharedChatMessageHandler(private val noteSharedChatMessageRepository: NoteSharedChatMessageRepository) {
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    fun append(chatId: String, role: NoteSharedChatMessageRole, authorUserId: String?, content: String) {
        noteSharedChatMessageRepository.save(NoteSharedChatMessage.create(chatId, role, authorUserId, content))
    }
}
