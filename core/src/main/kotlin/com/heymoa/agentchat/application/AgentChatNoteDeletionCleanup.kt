package com.heymoa.agentchat.application

import com.heymoa.note.application.NoteDeletionCleanup
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Component

@Component
class AgentChatNoteDeletionCleanup(private val deletion: AgentChatDeletionHandler) : NoteDeletionCleanup {
    private val log = LoggerFactory.getLogger(javaClass)

    override fun deleteReferences(noteId: String, projectId: String, requestedBy: String) {
        val chats = deletion.delete(AgentChatDeletionTarget.OnlyAboutNote(noteId, projectId))
        if (chats.isEmpty()) return
        log.info("노트 삭제로 에이전트 챗 삭제: userId={}, noteId={}, chatCount={}", requestedBy, noteId, chats.size)
    }
}
