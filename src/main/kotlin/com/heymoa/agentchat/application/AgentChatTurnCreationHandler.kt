package com.heymoa.agentchat.application

import com.heymoa.agentchat.application.exception.AgentChatNotFoundException
import com.heymoa.agentchat.application.exception.AgentChatTurnInProgressException
import com.heymoa.agentchat.domain.AgentChatMessage
import com.heymoa.agentchat.domain.AgentChatTurn
import com.heymoa.agentchat.domain.ScopeRef
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Transactional
import java.time.Clock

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
    private val eventLog: AgentChatEventLog,
    private val clock: Clock,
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

        // **이 턴이 시작되기 직전의 경계를 굳혀 둔다.** 답이 흐르는 중에 새로고침하면
        // 히스토리에는 그 답이 아직 없으므로(끝나야 저장된다) 커서가 이 값이어야 한다 —
        // 로그의 마지막 번호를 주면 이미 흘러간 토큰 뒤를 가리켜 답의 앞부분이 사라진다.
        //
        // 앞 턴은 여기 오기 전에 이미 확정됐고(안 그러면 위에서 409다) 종료 프레임은 발행
        // 즉시 굳으므로, 이 값이 앞 턴의 꼬리보다 뒤로 갈 일이 없다.
        val turn = turnRepository.save(AgentChatTurn.start(chatId, startSeq = eventLog.maxSeq(chatId) ?: 0))
        val turnId = requireNotNull(turn.id)
        messageRepository.save(AgentChatMessage.createUser(chatId, turnId, message, scope))
        chat.titleFromFirstQuestion(message)
        // ★ **목록 정렬이 참이 되는 자리다.** 메시지도 턴도 다른 표라 대화 행을 건드리는 것이
        // 없으면 정렬이 조용히 생성 역순이 되고, 그 거짓이 **화면상 멀쩡하다.**
        //
        // 번호 블록을 떼는 UPDATE 에 기대면 안 된다 — 블록이 1,000이라 첫 턴에서 뗀 것을
        // 그 뒤 턴들이 재사용하고 그동안 아예 안 돈다 (APP-488).
        agentChatRepository.touch(chatId, clock.instant())

        return StartedTurn(turnId, turn.startSeq)
    }
}
