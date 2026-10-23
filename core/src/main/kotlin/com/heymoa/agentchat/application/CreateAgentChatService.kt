package com.heymoa.agentchat.application

import com.heymoa.agentchat.application.dto.AgentChatResult
import com.heymoa.agentchat.application.dto.CreateAgentChatCommand
import com.heymoa.agentchat.domain.AgentChat
import com.heymoa.shared.application.UserEventHints
import com.heymoa.shared.application.afterCommit
import com.heymoa.shared.domain.UserEventHint
import com.heymoa.workspace.application.WorkspaceAccessHandler
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

/**
 * 대화는 언제나 워크스페이스 아래 생긴다. 회의록 안에서 열어도 그 회의록은 소유자가 아니라 첫 질문의 범위로 붙는다.
 * 동시에 만들면 대화가 여럿 생기는 것이 정답이다.
 *
 * 멤버 행을 `FOR SHARE` 로 읽는다 — 나가기·추방과 겹쳐도 떠난 사람의 대화가 새로 남지 않는다. 이탈이 먼저면 404 이고, 만들기가
 * 먼저면 이탈의 대화 정리([DeleteAgentChatsOnMembershipEnded])가 이 대화를 본다(APP-1415).
 */
@Service
class CreateAgentChatService(
    private val agentChatRepository: AgentChatRepository,
    private val workspaceAccessHandler: WorkspaceAccessHandler,
    private val hints: UserEventHints,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    @Transactional
    operator fun invoke(userId: String, workspaceId: String, command: CreateAgentChatCommand): AgentChatResult {
        workspaceAccessHandler.requireMemberForShare(workspaceId, userId)
        val chat = AgentChatResult.from(agentChatRepository.save(AgentChat.create(userId, workspaceId, command.title)))
        hints.publishAfterCommit(UserEventHint.ChatsChanged(userId, workspaceId))
        afterCommit { log.info("에이전트 챗 생성 완료: userId={}, workspaceId={}, chatId={}", userId, workspaceId, chat.chatId) }
        return chat
    }
}
