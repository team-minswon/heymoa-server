package com.heymoa.agentchat.application

import com.heymoa.agentchat.application.SettleAgentChatTurnHandler.Forced
import com.heymoa.agentchat.application.SettleAgentChatTurnHandler.TimeoutGuard
import com.heymoa.agentchat.application.dto.StreamFrame
import com.heymoa.agentchat.domain.AgentChatTurn
import com.heymoa.agentchat.domain.AgentChatTurnStatus
import com.heymoa.agentchat.domain.TurnFailureCode
import com.heymoa.shared.infra.AgentChatTurnWatchdogProperties
import org.slf4j.LoggerFactory
import org.springframework.dao.DataAccessResourceFailureException
import org.springframework.dao.QueryTimeoutException
import org.springframework.stereotype.Service
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.util.concurrent.ConcurrentHashMap

@Service
class FailStaleAgentChatTurnsService(
    private val turnRepository: AgentChatTurnRepository,
    private val reader: AgentChatStreamReadPort,
    private val writer: AgentChatStreamWritePort,
    private val settleAgentChatTurnHandler: SettleAgentChatTurnHandler,
    private val clock: Clock,
    private val turnMetrics: AgentChatTurnMetrics,
    private val properties: AgentChatTurnWatchdogProperties = AgentChatTurnWatchdogProperties(),
) {
    private val log = LoggerFactory.getLogger(javaClass)

    @Volatile
    private var lastFailure: String? = null

    private val lastSeenByTurn = ConcurrentHashMap<String, Instant>()

    private val lastLivenessByToken = ConcurrentHashMap<String, Instant>()

    operator fun invoke(): Int {
        val now = clock.instant()
        val threshold = now.minus(STALE_WINDOW)
        var settled = 0
        var failure: String? = null
        val live = turnRepository.findAllLive()
        lastSeenByTurn.keys.retainAll(live.mapTo(HashSet()) { it.id })
        if (properties.heartbeatEnabled) {
            lastLivenessByToken.keys.retainAll(live.mapNotNullTo(HashSet()) { it.heartbeatToken })
        }
        // 멈춘 Valkey 는 부를 때마다 명령 타임아웃만큼 붙잡습니다. 한 번 안 닿으면 이 tick 에는 다시 부르지 않습니다.
        var unreachable: Throwable? = null
        for (turn in live) {
            runCatching {
                val tail =
                    unreachable?.let { Result.failure(it) } ?: runCatching { reader.tail(requireNotNull(turn.id)) }
                tail.exceptionOrNull()?.takeIf(::isUnreachable)?.let { unreachable = it }
                val heartbeat = {
                    if (properties.heartbeatEnabled &&
                        turn.status == AgentChatTurnStatus.IN_PROGRESS && turn.heartbeatToken != null
                    ) {
                        val read = unreachable?.let { Result.failure<String?>(it) }
                            ?: runCatching { reader.heartbeatToken(requireNotNull(turn.id)) }
                        read.exceptionOrNull()?.takeIf(::isUnreachable)?.let { unreachable = it }
                        read
                    } else {
                        null
                    }
                }
                if (inspect(turn, tail, threshold, heartbeat, now)) settled++
            }.onFailure { failure = it.javaClass.simpleName }
        }
        if (failure != null && failure != lastFailure) {
            log.warn("워치독 턴 정산 실패: exception={}", failure)
        }
        lastFailure = failure
        if (settled > 0) log.info("워치독 턴 정산 완료: count={}", settled)
        turnMetrics.watchdogTicked(
            live.count { it.status == AgentChatTurnStatus.IN_PROGRESS },
            live.count { it.status == AgentChatTurnStatus.WAITING_APPROVAL },
        )
        return settled
    }

    private fun isUnreachable(e: Throwable) = e is DataAccessResourceFailureException || e is QueryTimeoutException

    private fun inspect(
        turn: AgentChatTurn,
        read: Result<StreamFrame?>,
        threshold: Instant,
        heartbeat: () -> Result<String?>?,
        now: Instant,
    ): Boolean {
        val turnId = requireNotNull(turn.id)
        val tail = read.getOrElse { e ->
            if ((
                    StaleTurns.isUnreadTimeout(turn.status, lastSeenByTurn[turnId], turn.updatedAt, threshold) ||
                        livenessExpired(turn, heartbeat(), now)
                    ) &&
                timeOutUnread(turn)
            ) {
                log.warn("워치독 턴 정산 완료: turnId={}, reason=stream_unread, exception={}", turnId, e.javaClass.simpleName)
                return true
            }
            throw e
        }
        if (StaleTurns.settlesFirst(turn.status, tail) &&
            settleAgentChatTurnHandler.settle(turn.chatId, turnId, Settler.WATCHDOG)
        ) {
            return true
        }
        val staleness = StaleTurns.stalenessOf(turn.status, tail, turn.updatedAt, threshold)
        staleness.lastSeen?.let { lastSeenByTurn[turnId] = it }
        if (staleness.stale) return timeOutStalled(turn, AgentChatTurnMetrics.REASON_NO_PROGRESS)
        return livenessExpired(turn, heartbeat(), now) &&
            timeOutStalled(turn, AgentChatTurnMetrics.REASON_NO_HEARTBEAT)
    }

    private fun livenessExpired(turn: AgentChatTurn, read: Result<String?>?, now: Instant): Boolean {
        if (read == null) return false
        val token = turn.heartbeatToken ?: return false
        if (read.isSuccess && read.getOrNull() == token) {
            lastLivenessByToken[token] = now
            return false
        }
        val baseline = if (read.isFailure) {
            maxOf(turn.updatedAt, lastLivenessByToken.getOrPut(token) { now })
        } else {
            turn.updatedAt
        }
        return baseline.isBefore(now.minus(properties.livenessWindow))
    }

    private fun timeOutUnread(turn: AgentChatTurn): Boolean {
        val turnId = requireNotNull(turn.id)
        if (!settleAgentChatTurnHandler.settleUnread(turn.chatId, turnId, Settler.WATCHDOG, timeoutOf(turn))) {
            return false
        }
        turnMetrics.watchdogTimedOut(AgentChatTurnMetrics.REASON_STREAM_UNREAD)
        return true
    }

    private fun timeOutStalled(turn: AgentChatTurn, reason: String): Boolean {
        val turnId = requireNotNull(turn.id)
        if (!settleAgentChatTurnHandler.settle(turn.chatId, turnId, Settler.WATCHDOG, timeoutOf(turn))) return false
        turnMetrics.watchdogTimedOut(reason)
        runCatching { writer.markCancelled(turnId) }
            .onFailure {
                log.warn(
                    "취소 키 설정 실패: turnId={}, reason=watchdog_timeout, exception={}",
                    turnId,
                    it.javaClass.simpleName,
                )
            }
        return true
    }

    private fun timeoutOf(turn: AgentChatTurn) =
        Forced.Failed(TurnFailureCode.TURN_TIMEOUT, TimeoutGuard(turn.updatedAt, turn.heartbeatToken))

    companion object {
        val STALE_WINDOW: Duration = Duration.ofMinutes(5)
    }
}
