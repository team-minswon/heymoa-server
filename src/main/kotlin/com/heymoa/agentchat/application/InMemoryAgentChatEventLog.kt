package com.heymoa.agentchat.application

import com.heymoa.agentchat.application.dto.AgentChatEvent
import com.heymoa.agentchat.application.dto.AgentChatEventReplay
import com.heymoa.agentchat.application.dto.STREAM_CLOSING_EVENTS
import com.heymoa.agentchat.infra.AgentChatMetrics
import org.springframework.stereotype.Component
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.util.concurrent.ConcurrentHashMap

/**
 * [AgentChatEventLog]를 프로세스 메모리에 세운다.
 *
 * **인스턴스가 하나인 것이 성립 조건이다.** 둘이 되면 재생이 반만 닿고 그것이 오류로 안
 * 드러난다 — 브라우저는 「그 사이엔 아무것도 없었다」로 읽는다. 지금 서버가 한 대라 성립하고,
 * 늘리는 순간 [AgentChatEventLog]를 Redis 구현으로 갈아끼워야 한다.
 *
 * **재시작하면 통째로 사라진다.** 되돌리지 않는다 — 릴레이가 인프로세스라 프로세스와 함께
 * 턴도 죽고, 완성된 답은 `agent_chat_messages` 에 이미 있다. 로그가 덮는 것은 **도는 턴의
 * 중간**뿐이고 그 턴은 재시작으로 이미 없다.
 *
 * 변경은 전부 [ConcurrentHashMap.compute] 안에서만 일어난다 — 키 단위 직렬화를 맵에서 이미
 * 사 온다. **밖에서 읽는 상태가 하나도 없는 것이 그 성립 조건이다.**
 */
@Component
class InMemoryAgentChatEventLog(
    private val clock: Clock,
    private val turnRepository: AgentChatTurnRepository,
    private val metrics: AgentChatMetrics,
) : AgentChatEventLog {
    private val logs = ConcurrentHashMap<String, ChatLog>()

    override fun appendAll(events: List<AgentChatEvent>) {
        if (events.isEmpty()) return
        // 한 묶음이 한 대화의 것이라는 계약이지만, 어겨도 **조용히 섞이지는 않게** 가른다.
        // 섞인 채 넣으면 대화 하나의 로그에 남의 번호가 들어가 재생이 남의 프레임을 준다.
        events.groupBy { it.chatId }.forEach { (chatId, chunk) ->
            logs.compute(chatId) { _, existing ->
                (existing ?: ChatLog()).apply { append(chunk, clock.instant(), metrics) }
            }
        }
    }

    override fun readAfter(chatId: String, after: Long): AgentChatEventReplay {
        // `compute` 로 읽는다. 밖에서 읽으면 목록과 바닥을 뜨는 사이에 트리밍이 끼어든다.
        var replay = EMPTY
        logs.computeIfPresent(chatId) { _, chatLog -> chatLog.also { replay = it.readAfter(after) } }
        return replay
    }

    override fun maxSeq(chatId: String): Long? {
        var max: Long? = null
        logs.computeIfPresent(chatId) { _, chatLog -> chatLog.also { max = it.maxSeq() } }
        return max
    }

    override fun deleteSettledBefore(threshold: Instant): Int {
        var deleted = 0
        for (chatId in logs.keys) {
            // **조용한지 먼저 보고 그 다음에 턴 행을 읽는다.** 순서를 뒤집으면 tick 마다 모든
            // 대화에 쿼리가 하나씩 난다.
            logs.computeIfPresent(chatId) { _, chatLog ->
                if (!chatLog.isIdleSince(threshold) || turnRepository.findLiveByChatId(chatId) != null) {
                    chatLog
                } else {
                    deleted++
                    null
                }
            }
        }
        return deleted
    }

    /**
     * 대화 하나의 로그. [floor]는 **버려진 마지막 번호**이고, 버릴 때마다 올라간다.
     *
     * [settledThrough]는 「여기까지가 이미 끝난 턴」이다. 종료 프레임의 위치로 잡는다 —
     * 프레임에 `turnId` 를 더해 소속을 직접 들게 하는 대신, APP-484 가 이미 만든
     * [STREAM_CLOSING_EVENTS]를 다시 쓴다. **프레임이 커지지 않는 쪽을 골랐다**(실측 48바이트).
     */
    private class ChatLog {
        private val events = ArrayDeque<AgentChatEvent>()
        private var floor = 0L
        private var settledThrough = 0
        private var lastAppendedAt: Instant = Instant.EPOCH

        fun append(chunk: List<AgentChatEvent>, now: Instant, metrics: AgentChatMetrics) {
            chunk.forEach { event ->
                events.addLast(event)
                if (event.name in STREAM_CLOSING_EVENTS) settledThrough = events.size
            }
            lastAppendedAt = now
            trim(metrics)
        }

        /**
         * 상한 둘을 **순서대로** 건다.
         *
         * 1. [SETTLED_EVENTS_KEPT] 초과 → **확정된 턴의 프레임만** 앞에서 버린다
         * 2. [SAFETY_VALVE_EVENTS] 초과 → 살아 있는 턴의 것도 버린다
         *
         * 둘을 가르는 이유: 1을 살아 있는 턴에도 적용하면 **긴 답 하나가 자기 앞부분을 스스로
         * 버린다.** 아직 아무도 그 답을 다 못 받았는데 재생이 닿지 못하는 구간이 생기고,
         * 그 구멍은 무증상으로 샌다. 2는 보관 정책이 아니라 **폭주 방어**다 — 끝나지 않는
         * 턴 하나가 힙을 다 먹는 것을 막는 마지막 선이다.
         */
        private fun trim(metrics: AgentChatMetrics) {
            while (events.size > SETTLED_EVENTS_KEPT && settledThrough > 0) discardFirst(metrics)
            while (events.size > SAFETY_VALVE_EVENTS) discardFirst(metrics)
        }

        private fun discardFirst(metrics: AgentChatMetrics) {
            floor = events.removeFirst().seq
            settledThrough = (settledThrough - 1).coerceAtLeast(0)
            // **링과 같은 이름으로 센다.** 둘 다 「재생이 닿지 못하는 구간이 생겼다」다.
            metrics.bufferEvicted(AgentChatMetrics.EVICT_REASON_OVERFLOW)
        }

        fun readAfter(after: Long): AgentChatEventReplay = AgentChatEventReplay(events.filter { it.seq > after }, floor)

        fun maxSeq(): Long? = events.lastOrNull()?.seq

        fun isIdleSince(threshold: Instant): Boolean = lastAppendedAt.isBefore(threshold)
    }

    companion object {
        private val EMPTY = AgentChatEventReplay(emptyList(), 0)

        /**
         * 확정된 턴의 프레임을 이만큼까지 들고 있는다. **안 잰 값이다** — 재는 법은 있다:
         * 릴레이가 턴마다 `eventCount` 를 찍으므로 그 로그가 곧 턴 하나의 프레임 수다.
         *
         * 좁히면 「방금 끝난 답」의 재생이 앞부터 비고, 넓히면 조용한 대화가 힙을 오래 문다.
         */
        const val SETTLED_EVENTS_KEPT = 2_000

        /**
         * 폭주 방어. 여기 닿으면 **살아 있는 턴의 것도** 버린다.
         *
         * 이 선이 없으면 끝나지 않는 턴 하나가 대화 하나의 로그를 무한히 키운다. 닿는 것 자체가
         * 이상 신호라 `agentchat.buffer.evicted` 가 그때 움직인다.
         */
        const val SAFETY_VALVE_EVENTS = 20_000

        /**
         * 마지막 굳힘 이후 이만큼 조용하면 버린다. 링의 `BUFFER_RETENTION` 과 **같은 값이지만
         * 같은 상수가 아니다** — 링은 「구독이 붙는 순간」을 덮고 로그는 「돌아와서 이어 보는
         * 거리」를 덮는다. 나중에 갈릴 값이라 처음부터 갈라 둔다.
         */
        val LOG_RETENTION: Duration = Duration.ofMinutes(5)
    }
}
