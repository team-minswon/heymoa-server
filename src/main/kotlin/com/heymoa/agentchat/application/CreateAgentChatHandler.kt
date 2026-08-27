package com.heymoa.agentchat.application

import com.heymoa.agentchat.application.dto.AgentChatResult
import com.heymoa.agentchat.application.dto.CreateAgentChatCommand
import com.heymoa.agentchat.domain.AgentChat
import com.heymoa.workspace.application.WorkspaceAccessHandler
import org.springframework.stereotype.Component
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
    /**
     * **비활성화도 flush 순서 강제도 없다.** 둘 다 부분 유니크 인덱스 하나를 지키려던 우회였고,
     * 그 인덱스가 사라지면서 함께 갔다 (APP-488).
     *
     * `REQUIRES_NEW` 도 같이 내렸다 — 그것이 필요했던 이유는 밖의 **재시도 루프**였다.
     */
    @Transactional
    fun create(userId: String, workspaceId: String, command: CreateAgentChatCommand): AgentChatResult {
        workspaceAccessHandler.requireMember(workspaceId, userId)
        return AgentChatResult.from(agentChatRepository.save(AgentChat.create(userId, workspaceId, command.title)))
    }
}
