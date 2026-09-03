package com.heymoa.agentchat.application

import com.heymoa.agentchat.application.SettleAgentChatTurnHandler.Forced
import com.heymoa.agentchat.domain.AgentChatTurn
import com.heymoa.agentchat.domain.TurnFailureCode
import com.heymoa.agentchat.infra.redis.AgentChatStreamReader
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import java.time.Clock
import java.time.Duration

/**
 * 1초 워치독. 도는 턴마다 스트림 꼬리를 본다.
 *
 * - 꼬리가 종료 프레임 → 정산. 브라우저가 없을 때 정산하는 유일한 손이다
 * - 꼬리가 5분 넘게 조용하다(키가 없으면 `updated_at` 기준) → `FAILED(TURN_TIMEOUT)`
 *
 * `WAITING_APPROVAL` 은 안 본다 — 사람을 기다리는 것은 정상이다. 두 인스턴스가 같은 초에 봐도
 * 정산의 조건부 UPDATE 가 한 번만 통과시킨다.
 */
@Service
class FailStaleAgentChatTurnsService(
    private val turnRepository: AgentChatTurnRepository,
    private val reader: AgentChatStreamReader,
    private val settleAgentChatTurnHandler: SettleAgentChatTurnHandler,
    private val clock: Clock,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    /** 1초 루프라 같은 실패를 매 tick 찍지 않는다. 실패 유형이 바뀔 때만 warn 한다. */
    @Volatile
    private var lastFailure: String? = null

    /** 굳힌 턴 수를 돌려준다. */
    operator fun invoke(): Int {
        val threshold = clock.instant().minus(STALE_WINDOW)
        var settled = 0
        var failure: String? = null
        for (turn in turnRepository.findAllInProgress()) {
            // 한 턴의 실패가 tick 을 죽이면 나머지 턴이 영영 안 굳는다. 이 턴만 건너뛴다.
            runCatching { if (inspect(turn, threshold)) settled++ }
                .onFailure { failure = it.javaClass.simpleName }
        }
        if (failure != null && failure != lastFailure) {
            log.warn("워치독 tick 에서 턴 정산이 실패했습니다: reason={}", failure)
        }
        lastFailure = failure
        if (settled > 0) log.info("워치독이 턴을 굳혔습니다: count={}", settled)
        return settled
    }

    private fun inspect(turn: AgentChatTurn, threshold: java.time.Instant): Boolean {
        val turnId = requireNotNull(turn.id)
        val tail = reader.tail(turnId)
        if (tail != null && TurnFrames.terminalStatusOf(tail) != null) {
            if (settleAgentChatTurnHandler.settle(turn.chatId, turnId)) return true
        }
        // `turn_failed` · `turn_cancelled` 가 꼬리면 이미 굳은 턴이 아직 IN_PROGRESS 로 보이는 틈이다. 건너뛴다.
        if (tail != null && tail.name in SERVER_TERMINAL_EVENTS) return false
        val lastSeen = tail?.at ?: turn.updatedAt
        if (lastSeen.isBefore(threshold)) {
            return settleAgentChatTurnHandler.settle(turn.chatId, turnId, Forced.Failed(TurnFailureCode.TURN_TIMEOUT))
        }
        return false
    }

    companion object {
        /**
         * 이만큼 조용하면 걷는다. **안 잰 값이다.** 좁히면 긴 도구 실행을 죽이고 넓히면 무한 스피너가
         * 길어진다.
         */
        val STALE_WINDOW: Duration = Duration.ofMinutes(5)

        private val SERVER_TERMINAL_EVENTS = setOf(TurnFrames.EVENT_TURN_FAILED, TurnFrames.EVENT_TURN_CANCELLED)
    }
}
