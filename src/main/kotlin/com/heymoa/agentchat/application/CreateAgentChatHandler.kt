package com.heymoa.agentchat.application

import com.heymoa.agentchat.application.dto.AgentChatResult
import com.heymoa.agentchat.application.dto.CreateAgentChatCommand
import com.heymoa.agentchat.domain.AgentChat
import com.heymoa.workspace.application.WorkspaceAccessHandler
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional

/**
 * 실제 생성 트랜잭션. Service의 self-invocation은 프록시를 타지 않아 @Transactional이
 * 무시되므로 별도 컴포넌트로 분리한다(`.claude/rules/architecture.md` "의존 방향은 한쪽입니다").
 *
 * **갈래가 하나뿐이다.** 대화는 언제나 워크스페이스 아래 생긴다 — 회의록 안에서 열어도
 * 그 회의록은 소유자가 아니라 **첫 질문의 범위**로 붙는다.
 */
@Component
class CreateAgentChatHandler(
    private val agentChatRepository: AgentChatRepository,
    private val workspaceAccessHandler: WorkspaceAccessHandler,
) {
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    fun create(userId: String, workspaceId: String, command: CreateAgentChatCommand): AgentChatResult {
        workspaceAccessHandler.requireMember(workspaceId, userId)
        deactivateActive(agentChatRepository.findActiveByUserIdAndWorkspaceId(userId, workspaceId))
        return AgentChatResult.from(agentChatRepository.save(AgentChat.create(userId, workspaceId, command.title)))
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
