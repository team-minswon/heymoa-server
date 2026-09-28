package com.heymoa.agentchat.application

import com.heymoa.agentchat.application.SettleAgentChatTurnHandler.Forced
import com.heymoa.agentchat.application.dto.AgentChatEventNames
import com.heymoa.agentchat.application.dto.StreamFrame
import com.heymoa.agentchat.domain.AgentChatTurn
import com.heymoa.agentchat.domain.AgentChatTurnStatus
import com.heymoa.agentchat.domain.TurnFailureCode
import com.heymoa.agentchat.infra.redis.AgentChatStreamReader
import com.heymoa.agentchat.infra.redis.AgentChatStreamWriter
import org.slf4j.LoggerFactory
import org.springframework.dao.DataAccessResourceFailureException
import org.springframework.dao.QueryTimeoutException
import org.springframework.stereotype.Service
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.util.concurrent.ConcurrentHashMap

/**
 * 1초 워치독. 안 끝난 턴마다 스트림 꼬리를 본다.
 *
 * - 꼬리가 종료 프레임 → 정산. 브라우저가 없을 때 정산하는 유일한 손이다
 * - `IN_PROGRESS` 인데 꼬리와 `updated_at` 둘 다 5분 넘게 조용하다 → `FAILED(TURN_TIMEOUT)`
 *
 * `WAITING_APPROVAL` 은 타임아웃을 안 잰다 — 사람을 기다리는 것은 정상이다. 그래도 꼬리는 본다.
 * 재개 응답이 유실되면 카드는 대기로 되돌아가는데 ai 는 끝까지 가므로, 그 답을 굳힐 손이 이것뿐이다.
 * 두 인스턴스가 같은 초에 봐도 정산의 조건부 UPDATE 가 한 번만 통과시킨다.
 */
@Service
class FailStaleAgentChatTurnsService(
    private val turnRepository: AgentChatTurnRepository,
    private val reader: AgentChatStreamReader,
    private val writer: AgentChatStreamWriter,
    private val settleAgentChatTurnHandler: SettleAgentChatTurnHandler,
    private val clock: Clock,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    /** 1초 루프라 같은 실패를 매 tick 찍지 않는다. 실패 유형이 바뀔 때만 warn 한다. */
    @Volatile
    private var lastFailure: String? = null

    /** 턴별로 마지막에 본 `max(꼬리, updated_at)`. 꼬리를 못 읽는 tick 에 이것으로 잰다. */
    private val lastSeenByTurn = ConcurrentHashMap<String, Instant>()

    /** 굳힌 턴 수를 돌려준다. */
    operator fun invoke(): Int {
        val threshold = clock.instant().minus(STALE_WINDOW)
        var settled = 0
        var failure: String? = null
        val live = turnRepository.findAllLive()
        lastSeenByTurn.keys.retainAll(live.mapTo(HashSet()) { it.id })
        // 멈춘 Valkey 는 부를 때마다 명령 타임아웃만큼 붙잡는다. 한 번 안 닿으면 이 tick 에는 다시 부르지 않는다.
        var unreachable: Throwable? = null
        for (turn in live) {
            // 한 턴의 실패가 tick 을 죽이면 나머지 턴이 영영 안 굳는다. 이 턴만 건너뛴다.
            runCatching {
                val tail =
                    unreachable?.let { Result.failure(it) } ?: runCatching { reader.tail(requireNotNull(turn.id)) }
                tail.exceptionOrNull()?.takeIf(::isUnreachable)?.let { unreachable = it }
                if (inspect(turn, tail, threshold)) settled++
            }.onFailure { failure = it.javaClass.simpleName }
        }
        if (failure != null && failure != lastFailure) {
            log.warn("워치독 tick 에서 턴 정산이 실패했습니다: reason={}", failure)
        }
        lastFailure = failure
        if (settled > 0) log.info("워치독이 턴을 굳혔습니다: count={}", settled)
        return settled
    }

    private fun isUnreachable(e: Throwable) = e is DataAccessResourceFailureException || e is QueryTimeoutException

    private fun inspect(turn: AgentChatTurn, read: Result<StreamFrame?>, threshold: Instant): Boolean {
        val turnId = requireNotNull(turn.id)
        val tail = read.getOrElse { e ->
            // Valkey 가 죽으면 ai 도 못 쓴다 — 진행은 마지막으로 본 때 멈췄다. 막 뜬 인스턴스는 본 적이 없어 `updated_at` 만 쓴다.
            val lastSeen = maxOf(lastSeenByTurn[turnId] ?: Instant.MIN, turn.updatedAt)
            if (turn.status == AgentChatTurnStatus.IN_PROGRESS && lastSeen.isBefore(threshold) &&
                timeOut(turn, unread = true)
            ) {
                log.warn("스트림을 못 읽어 마지막으로 본 시각으로 굳혔습니다: turnId={}, reason={}", turnId, e.javaClass.simpleName)
                return true
            }
            throw e
        }
        // 꼬리가 정하는 상태가 지금 상태면 이미 굳힌 것이다 — 승인 대기 턴의 꼬리가 그 카드인 경우.
        val terminal = tail?.let(TurnFrames::terminalStatusOf)
        if (terminal != null && terminal != turn.status) {
            if (settleAgentChatTurnHandler.settle(turn.chatId, turnId)) return true
        }
        if (turn.status != AgentChatTurnStatus.IN_PROGRESS) return false
        // `turn_failed` · `turn_cancelled` 가 꼬리면 이미 굳은 턴이 아직 IN_PROGRESS 로 보이는 틈이다. 건너뛴다.
        if (tail != null && tail.name in SERVER_TERMINAL_EVENTS) return false
        // 승인 직후는 ai 가 첫 프레임을 쓰기 전이라 꼬리가 옛 카드다. 재개가 `updated_at` 을 찍으므로 둘 중 최근 것을 본다.
        val lastSeen = maxOf(tail?.at ?: Instant.MIN, turn.updatedAt)
        lastSeenByTurn[turnId] = lastSeen
        return lastSeen.isBefore(threshold) && timeOut(turn, unread = false)
    }

    private fun timeOut(turn: AgentChatTurn, unread: Boolean): Boolean {
        val turnId = requireNotNull(turn.id)
        val forced = Forced.Failed(TurnFailureCode.TURN_TIMEOUT)
        val settled = if (unread) {
            settleAgentChatTurnHandler.settleUnread(turn.chatId, turnId, forced)
        } else {
            settleAgentChatTurnHandler.settle(turn.chatId, turnId, forced)
        }
        if (!settled) return false
        if (unread) return true
        // 정산이 커밋된 뒤다. 실패해도 DB 는 굳었다 — ai 만 몇 프레임 더 쓴다.
        runCatching { writer.markCancelled(turnId) }
            .onFailure { log.warn("취소 키를 못 세웠습니다: turnId={}, reason={}", turnId, it.javaClass.simpleName) }
        return true
    }

    companion object {
        /**
         * 이만큼 조용하면 걷는다. **안 잰 값이다.** 좁히면 긴 도구 실행을 죽이고 넓히면 무한 스피너가
         * 길어진다.
         */
        val STALE_WINDOW: Duration = Duration.ofMinutes(5)

        private val SERVER_TERMINAL_EVENTS = setOf(AgentChatEventNames.TURN_FAILED, AgentChatEventNames.TURN_CANCELLED)
    }
}
