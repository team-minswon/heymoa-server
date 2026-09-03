package com.heymoa.agentchat.application

import com.heymoa.agentchat.application.dto.AgentChatHistoryResult
import com.heymoa.agentchat.application.dto.AgentChatMessageResult
import com.heymoa.agentchat.application.dto.PendingApproval
import com.heymoa.agentchat.domain.AgentChatTurnStatus
import com.heymoa.agentchat.infra.redis.AgentChatStreamReader
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

@Service
class GetAgentChatMessagesService(
    private val agentChatAccessHandler: AgentChatAccessHandler,
    private val turnRepository: AgentChatTurnRepository,
    private val agentChatMessageQueryDao: AgentChatMessageQueryDao,
    private val scopeRefResolver: ScopeRefResolver,
    private val reader: AgentChatStreamReader,
    private val toolApprovalRepository: ToolApprovalRepository,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    /**
     * **범위를 읽을 때 다시 확인한다.** 대화가 회의록을 참조하지 않게 되면서 노트 삭제가
     * 채팅에 안 닿는다 — JSONB 에 죽은 id 가 남고, 그것을 화면이 못 그리게 여기서 제목을 지운다.
     *
     * 재검증은 **대화 하나에 쿼리 한 벌**이다. 행마다 부르면 메시지 수만큼 왕복이 난다.
     *
     * ★ **소유권이 아니라 현재 멤버십을 본다.** 재검증이 노트·프로젝트의 **지금 제목**을 다시
     * 당기므로, 소유권만 보면 워크스페이스에서 제거된 사람이 자기 옛 대화를 통해 그 뒤의 제목
     * 변경까지 계속 읽는다. 중계(`requireOwnedChatWithScope`)가 이미 같은 검사를 하고 있었고,
     * 여기만 빠져 있었다.
     */
    @Transactional(readOnly = true)
    operator fun invoke(userId: String, chatId: String): AgentChatHistoryResult {
        val chat = agentChatAccessHandler.requireOwnedChatWithCurrentMembership(userId, chatId)
        val messages = agentChatMessageQueryDao.findByChatId(chatId)
        // USER 행은 `scope`, ASSISTANT 행은 `refs` 를 든다. 밖에서는 같은 필드 하나로 보인다.
        val resolved = scopeRefResolver.resolveAll(chat.workspaceId, messages.map { it.scope ?: it.refs })
        // ★ **한 번만 읽고 둘을 파생한다.** 두 번 읽으면 READ_COMMITTED 에서 서로 다른
        // 스냅샷을 봐서, 그 사이 새 턴이 시작되면 `activeTurn=null` 인데
        // `lastTurn=IN_PROGRESS` 같은 **자기모순 응답**이 나간다.
        //
        // 「도는 턴」은 마지막 턴이 안 끝났을 때뿐이다 — `uq_agent_chat_turns_live` 가 대화당
        // 도는 턴을 하나로 묶어 두므로, 도는 턴이 있으면 그것이 곧 마지막 턴이다.
        val lastTurn = turnRepository.findLatestByChatId(chatId)
        val activeTurn = lastTurn?.takeUnless { it.status.terminal }
        return AgentChatHistoryResult(
            messages = messages.zip(resolved) { projection, scope -> AgentChatMessageResult.from(projection, scope) },
            activeTurn = activeTurn,
            lastTurn = lastTurn,
            // 카드까지의 행은 정산이 이미 넣었다. 그 뒤부터 재생해야 THINKING·TOOL 이 두 벌로 안 그려진다.
            cursor = activeTurn?.let { cursorOf(requireNotNull(it.id)) },
            // **승인 대기일 때만 카드를 싣는다.** 만료를 안 두므로 중지된 옛 턴의 `PENDING`
            // 행이 저절로 사라지지 않고, 상태로 안 가르면 그것이 새 턴 위에 「눌러도 404 인
            // 카드」로 뜬다.
            pendingApproval = activeTurn
                ?.takeIf { it.status == AgentChatTurnStatus.WAITING_APPROVAL }
                ?.let { toolApprovalRepository.findPendingByTurnId(requireNotNull(it.id)) }
                ?.let { PendingApproval(it.id, it.tool, it.summary, it.args) },
        )
    }

    /** 마지막 승인 카드의 entry id. Redis 예외면 null — 처음부터 재생하고 겹치면 web 이 히스토리로 접는다. */
    private fun cursorOf(turnId: String): String? = runCatching {
        reader.readAll(turnId).lastOrNull { it.name == ToolApprovalEventHandler.EVENT_APPROVAL_REQUEST }?.id
    }.getOrElse {
        log.warn("턴 스트림을 읽지 못해 커서 없이 답합니다: turnId={}, reason={}", turnId, it.javaClass.simpleName)
        null
    }
}
