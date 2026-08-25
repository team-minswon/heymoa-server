package com.heymoa.agentchat.application

import com.heymoa.agentchat.application.exception.AgentChatTurnInProgressException
import com.heymoa.agentchat.domain.ScopeRef
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.stereotype.Component

/** 시작된 턴. [turnId]는 화면의 중지 버튼이 기다리는 값이다. */
data class StartedTurn(val turnId: String, val startSeq: Long)

/**
 * 질문 하나를 **행으로** 세운다. 턴 행과 질문 행이 함께 들어가고, 첫 질문이면 대화 제목도 채운다.
 *
 * **실행을 여기서 시작하지 않는다.** 행이 먼저 굳고 나서 릴레이가 붙는 것이 순서다 — 실행이
 * 거부돼도 「무엇을 재시도하나」가 남아야 하기 때문이다.
 *
 * **범위 경계 검증은 여기 없다.** 그것은 스트림을 열기 전 동기 구간에서 이미 끝났다
 * ([RelayAgentChatMessageService.requireOwnedChatWithScope]). 소유권만 한 번 더 보는데,
 * 그 이유는 [AgentChatTurnCreationHandler.create]에 적어 두었다.
 *
 * 트랜잭션을 [AgentChatTurnCreationHandler]로 가른 이유는 유니크 위반을 **그 트랜잭션 밖에서**
 * 잡아야 해서다. 안에서 잡으면 그 트랜잭션이 rollback-only가 되어 뒤이은 조회가 통째로 죽는다.
 */
@Component
class StartAgentChatTurnHandler(
    private val creationHandler: AgentChatTurnCreationHandler,
    private val turnRepository: AgentChatTurnRepository,
) {
    fun start(userId: String, chatId: String, message: String, scope: List<ScopeRef>): StartedTurn = try {
        creationHandler.create(userId, chatId, message, scope)
    } catch (_: DataIntegrityViolationException) {
        // 사전 확인을 지나온 경합이다. 그 사이 턴이 끝났으면 activeTurnId 가 null 이고,
        // 화면은 그것도 「이어받아라」로 읽는다 — 다시 물어보면 된다.
        throw AgentChatTurnInProgressException(turnRepository.findLiveByChatId(chatId)?.id)
    }
}
