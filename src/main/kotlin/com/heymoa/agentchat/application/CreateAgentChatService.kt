package com.heymoa.agentchat.application

import com.heymoa.agentchat.application.dto.AgentChatResult
import com.heymoa.agentchat.application.dto.CreateAgentChatCommand
import com.heymoa.agentchat.domain.AgentChat
import com.heymoa.note.application.NoteAccessHandler
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

@Service
class CreateAgentChatService(
    private val agentChatRepository: AgentChatRepository,
    private val noteAccessHandler: NoteAccessHandler,
) {
    @Transactional
    operator fun invoke(userId: String, command: CreateAgentChatCommand): AgentChatResult {
        command.noteId?.let { noteAccessHandler.requireNoteMember(userId, it) }
        val chat = agentChatRepository.save(AgentChat.create(userId, command.noteId, command.title))
        return AgentChatResult.from(chat)
    }
}
