package com.heymoa.agentchat.application

import com.heymoa.agentchat.application.dto.AgentChatResult
import com.heymoa.agentchat.application.dto.CreateAgentChatCommand
import com.heymoa.agentchat.domain.AgentChat
import com.heymoa.note.application.NoteAccessHandler
import com.heymoa.project.application.ProjectRepository
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

@Service
class CreateAgentChatService(
    private val agentChatRepository: AgentChatRepository,
    private val noteAccessHandler: NoteAccessHandler,
    private val projectRepository: ProjectRepository,
) {
    @Transactional
    operator fun invoke(userId: String, command: CreateAgentChatCommand): AgentChatResult {
        // V10 이후 임시 브릿지: noteId 필수 경로만 동작. Task 2에서 scope 분기로 재작성된다.
        val note = command.noteId?.let { noteAccessHandler.requireNoteMember(userId, it) }
            ?: throw IllegalArgumentException("scope 재작성 전 임시로 noteId가 필요합니다.")
        val project = requireNotNull(projectRepository.findById(note.projectId))
        val chat = agentChatRepository.save(
            AgentChat.createNoteScope(userId, requireNotNull(project.workspaceId), command.noteId, command.title),
        )
        return AgentChatResult.from(chat)
    }
}
