package com.heymoa.agentchat.application

import com.heymoa.agentchat.application.exception.AgentChatTurnInProgressException
import com.heymoa.agentchat.domain.ScopeRef
import com.heymoa.common.infra.persistence.DbConstraint
import com.heymoa.common.infra.persistence.DbConstraint.Companion.violates
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.stereotype.Component

/**
 * 질문 하나를 행으로 세운다. 턴 행과 질문 행이 함께 들어가고, 첫 질문이면 대화 제목도 채운다.
 *
 * 실행을 여기서 시작하지 않는다. 행이 먼저 굳고 나서 ai 를 부르는 것이 순서다 — ai 가
 * 거부해도 「무엇을 재시도하나」가 남아야 하기 때문이다.
 *
 * 범위 경계 검증은 여기 없다. 그것은 [SendAgentChatMessageService] 가 먼저 끝냈다. 소유권만 한 번 더 보는데,
 * 그 이유는 [AgentChatTurnCreationHandler.create]에 적어 두었다.
 *
 * 트랜잭션을 [AgentChatTurnCreationHandler]로 가른 이유는 유니크 위반을 그 트랜잭션 밖에서
 * 잡아야 해서다. 안에서 잡으면 그 트랜잭션이 rollback-only가 되어 뒤이은 조회가 통째로 죽는다.
 */
@Component
class StartAgentChatTurnHandler(
    private val creationHandler: AgentChatTurnCreationHandler,
    private val turnRepository: AgentChatTurnRepository,
) {
    fun start(userId: String, chatId: String, message: String, scope: List<ScopeRef>): String = try {
        creationHandler.create(userId, chatId, message, scope)
    } catch (e: DataIntegrityViolationException) {
        // 사전 확인을 지나온 경합이다. 그 사이 턴이 끝났으면 activeTurnId 가 null 이고,
        // 화면은 그것도 「이어받아라」로 읽는다 — 다시 물어보면 된다.
        //
        // 살아 있는 턴 제약이 아니면 다시 던진다. 외래키·NOT NULL 위반까지 「이미 진행 중」으로
        // 답하면 사용자에게 엉뚱한 안내를 하고 버그가 조용히 묻힌다.
        if (!e.violates(DbConstraint.AGENT_CHAT_TURN_LIVE)) throw e
        throw AgentChatTurnInProgressException(turnRepository.findLiveByChatId(chatId)?.id)
    }

    /** 접수 전에 거절된 턴을 지운다. ai 가 시작하지 않은 턴만 넘긴다 — 프레임이 하나라도 났으면 정산이 맞다. */
    fun discard(turnId: String) = creationHandler.discard(turnId)
}
