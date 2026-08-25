package com.heymoa.agentchat.application

import com.heymoa.agentchat.application.exception.AgentChatNotFoundException
import com.heymoa.agentchat.application.exception.AgentChatTurnInProgressException
import com.heymoa.agentchat.domain.AgentChatMessage
import com.heymoa.agentchat.domain.AgentChatTurn
import com.heymoa.agentchat.domain.ScopeRef
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Transactional

/**
 * 턴 행 · 질문 행 · 제목이 **한 트랜잭션**으로 들어간다. 셋 중 하나만 남으면 화면이 답할 수
 * 없는 상태가 된다 — 질문 없는 턴은 무엇을 재시도할지 모르고, 턴 없는 질문은 영원히 답이 없다.
 *
 * [StartAgentChatTurnHandler]와 갈라 둔 이유가 여기 있다. 유니크 위반은 이 트랜잭션을
 * rollback-only로 만들므로, 잡아서 409로 바꾸는 일은 **밖에서** 해야 한다.
 */
@Component
class AgentChatTurnCreationHandler(
    private val agentChatRepository: AgentChatRepository,
    private val turnRepository: AgentChatTurnRepository,
    private val messageRepository: AgentChatMessageRepository,
) {
    /**
     * **소유권을 한 번 더 본다.** 스트림을 열기 전 검증이 이미 봤지만, 여기서 안 보면 이 핸들러는
     * 「불러 준 `chatId`를 믿는」 모양이 된다 — 다음 호출자가 검증을 빠뜨리면 조용히 열린다.
     * 인덱스 조회 하나 값이다.
     */
    @Transactional
    fun create(userId: String, chatId: String, message: String, scope: List<ScopeRef>): StartedTurn {
        val chat = agentChatRepository.findByIdAndUserId(chatId, userId) ?: throw AgentChatNotFoundException()

        // 흔한 쪽을 여기서 거른다 — 답이 도는 중에 또 보낸 경우다. DB 제약을 예외로 받으면
        // 트랜잭션이 죽어서 「어느 턴이 도나」를 그 자리에서 못 물어본다.
        turnRepository.findLiveByChatId(chatId)?.let { throw AgentChatTurnInProgressException(it.id) }

        // seq 발급은 APP-485 것이다. 여기서는 자리만 0으로 둔다.
        val turn = turnRepository.save(AgentChatTurn.start(chatId, startSeq = 0))
        val turnId = requireNotNull(turn.id)
        messageRepository.save(AgentChatMessage.createUser(chatId, turnId, message, scope))
        chat.titleFromFirstQuestion(message)

        return StartedTurn(turnId, turn.startSeq)
    }
}
