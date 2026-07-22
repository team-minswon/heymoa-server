package com.heymoa.agentchat.application

import com.heymoa.agentchat.application.dto.AgentChatResult
import com.heymoa.agentchat.application.dto.GetActiveAgentChatQuery
import com.heymoa.agentchat.domain.AgentChatScope
import com.heymoa.note.application.NoteAccessHandler
import com.heymoa.workspace.application.WorkspaceAccessHandler
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

@Service
class GetActiveAgentChatService(
    private val agentChatRepository: AgentChatRepository,
    private val noteAccessHandler: NoteAccessHandler,
    private val workspaceAccessHandler: WorkspaceAccessHandler,
) {
    @Transactional(readOnly = true)
    operator fun invoke(userId: String, query: GetActiveAgentChatQuery): AgentChatResult? {
        val chat = when (query.scope) {
            AgentChatScope.WORKSPACE -> {
                val workspaceId = requireNotNull(query.workspaceId) { "workspace 스코프는 workspaceId가 필요합니다." }
                workspaceAccessHandler.requireMember(workspaceId, userId)
                agentChatRepository.findActiveByUserIdAndWorkspaceId(userId, workspaceId)
            }

            AgentChatScope.NOTE -> {
                val noteId = requireNotNull(query.noteId) { "note 스코프는 noteId가 필요합니다." }
                noteAccessHandler.requireNoteMember(userId, noteId)
                agentChatRepository.findActiveByUserIdAndNoteId(userId, noteId)
            }
        }
        return chat?.let(AgentChatResult::from)
    }
}
