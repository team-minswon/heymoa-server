package com.heymoa.agentchat.application

import com.heymoa.agentchat.application.dto.AgentChatResult
import com.heymoa.agentchat.application.dto.CreateAgentChatCommand
import com.heymoa.agentchat.domain.AgentChat
import com.heymoa.agentchat.domain.AgentChatScope
import com.heymoa.note.application.NoteAccessHandler
import com.heymoa.project.application.ProjectRepository
import com.heymoa.project.application.exception.ProjectNotFoundException
import com.heymoa.workspace.application.WorkspaceAccessHandler
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional

/**
 * 실제 생성 트랜잭션. Service의 self-invocation은 프록시를 타지 않아 @Transactional이
 * 무시되므로 별도 컴포넌트로 분리한다(`.claude/rules/architecture.md` "의존 방향은 한쪽입니다").
 */
@Component
class CreateAgentChatHandler(
    private val agentChatRepository: AgentChatRepository,
    private val noteAccessHandler: NoteAccessHandler,
    private val workspaceAccessHandler: WorkspaceAccessHandler,
    private val projectRepository: ProjectRepository,
) {
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    fun create(userId: String, command: CreateAgentChatCommand): AgentChatResult {
        val chat = when (command.scope) {
            AgentChatScope.WORKSPACE -> {
                val workspaceId = requireNotNull(command.workspaceId) { "workspace 스코프는 workspaceId가 필요합니다." }
                workspaceAccessHandler.requireMember(workspaceId, userId)
                deactivateActive(agentChatRepository.findActiveByUserIdAndWorkspaceId(userId, workspaceId))
                AgentChat.createWorkspaceScope(userId, workspaceId, command.title)
            }

            AgentChatScope.NOTE -> {
                val noteId = requireNotNull(command.noteId) { "note 스코프는 noteId가 필요합니다." }
                // 락으로 읽는다 — 잠금 없이 읽으면 삭제가 먼저 커밋됐을 때 INSERT가
                // fk_agent_chats_note 위반으로 500이 된다. 같은 락을 지나면 404로 갈린다.
                val note = noteAccessHandler.requireNoteMemberForUpdate(userId, noteId)
                val project = projectRepository.findById(note.projectId) ?: throw ProjectNotFoundException()
                deactivateActive(agentChatRepository.findActiveByUserIdAndNoteId(userId, noteId))
                AgentChat.createNoteScope(userId, project.workspaceId, noteId, command.title)
            }
        }
        return AgentChatResult.from(agentChatRepository.save(chat))
    }

    // Hibernate는 같은 트랜잭션 안에서도 insert를 update보다 먼저 flush한다.
    // deactivate만 하고 바로 새 세션을 insert하면 partial unique index(active 대상 1건)에
    // 두 활성 행이 동시에 걸려 실패하므로, 새 세션을 만들기 전에 즉시 flush로 순서를 강제한다.
    private fun deactivateActive(existing: AgentChat?) {
        if (existing == null) return
        existing.deactivate()
        agentChatRepository.flush()
    }
}
