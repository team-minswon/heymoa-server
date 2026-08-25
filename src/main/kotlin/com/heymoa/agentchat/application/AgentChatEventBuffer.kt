package com.heymoa.agentchat.application

import com.heymoa.agentchat.application.dto.AgentChatEvent
import com.heymoa.agentchat.application.dto.STREAM_CLOSING_EVENTS
import com.heymoa.agentchat.infra.AgentChatMetrics
import org.springframework.stereotype.Component
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

/**
 * 턴이 만든 이벤트를 잠깐 들고 있다가 붙어 있는 구독자에게 나눠 준다.
 * **연결과 실행을 가르는 자리다** — 턴은 여기로 발행하고 끝나고, 브라우저는 언제 붙든
 * [subscribe]로 이어받는다. 둘은 서로를 모른다.
 *
 * 이 분리 하나로 넷이 같이 풀린다: 취소 전파(브라우저 끊김 = 구독 해제일 뿐) · 재진입
 * 이어받기 · 멀티탭 팬아웃(구독자가 여럿이어도 릴레이는 하나) · 승인 후 재개.
 *
 * 단위가 **턴이 아니라 대화**인 이유: 승인 흐름이 한 턴을 두 스트림으로 자른다(APP-487).
 * 턴으로 자르면 그 이음매에 구멍이 난다.
 *
 * 하트비트는 여기 안 들어온다. 연결당 사실이라 구독자가 0인 턴은 하나도 안 쏴야 한다.
 */
@Component
class AgentChatEventBuffer(private val clock: Clock, private val metrics: AgentChatMetrics) {
    private val buffers = ConcurrentHashMap<String, ChatBuffer>()

    /**
     * 이벤트를 버퍼에 넣고 붙어 있는 구독자 전부에게 흘린다. **구독자가 없어도 정상이다** —
     * 탭을 닫아도 턴이 계속 도는 것이 이 설계의 요점이다.
     */
    fun publish(event: AgentChatEvent) {
        // compute 로 감싸 같은 대화의 publish·subscribe·evict 가 서로 끼어들지 못하게 한다.
        // 붙는 순간과 발행하는 순간이 갈리면 그 틈의 이벤트를 새 구독자가 통째로 놓친다.
        buffers.compute(event.chatId) { _, existing ->
            (existing ?: ChatBuffer(clock.instant())).apply { append(event, clock.instant(), metrics) }
        }
    }

    /**
     * **아직 안 끝난 구간**부터 이어받는다. 밀린 것은 구독 시점에 큐로 미리 부어 두므로
     * 「밀린 것 먼저, 그다음 실시간」의 이음매가 아예 없다 — 그 경계가 이 구조에서 제일 새기
     * 쉬운 자리다.
     *
     * ★ **끝난 턴의 것은 안 준다.** 버퍼는 대화 단위인데 스트림은 턴 단위라, 그냥 다 부으면
     * 두 번째 질문의 구독이 첫 턴의 `message_end`를 먼저 받아 **앞 답을 재생하고 닫힌다.**
     * 보관이 5분이라 「방금 답을 받고 바로 다음 질문」이 정확히 그 모양이다.
     *
     * **커서로 이어받는 것은 여기 없다.** `?after=` 재생은 APP-486 이 낸다.
     *
     * 다 쓰면 [Subscription.close]로 떼야 한다. 안 떼면 보관 만료 청소가 이 대화를 영영 건너뛴다.
     */
    fun subscribe(chatId: String): Subscription {
        val subscription = Subscription(metrics) { detach(chatId, it) }
        buffers.compute(chatId) { _, existing ->
            (existing ?: ChatBuffer(clock.instant())).apply { attach(subscription) }
        }
        return subscription
    }

    /** 워치독 tick 이 부른다. 별도 스케줄러를 두지 않는다. */
    fun evictIdle(): Int = evictIdleAt(clock.instant())

    /**
     * 오래 조용한 대화의 버퍼를 버린다. 정리한 대화 수를 돌려준다.
     *
     * **구독자가 붙어 있으면 건너뛴다.** 지우면 그 구독이 조용히 굶는다 — 큐는 살아 있는데
     * 아무도 그 큐에 더 넣지 않으므로 오류 없이 영원히 기다린다.
     *
     * `now`를 인자로 받는 이유는 검사가 시간을 밀 수 있어야 해서다. 고정 [Clock] 하나로는
     * 경계를 넘기는 것 자체를 검사할 수 없다.
     */
    fun evictIdleAt(now: Instant): Int {
        val threshold = now.minus(BUFFER_RETENTION)
        var evicted = 0
        for (chatId in buffers.keys) {
            buffers.computeIfPresent(chatId) { _, buffer ->
                if (buffer.isIdleSince(threshold)) {
                    evicted++
                    null
                } else {
                    buffer
                }
            }
        }
        return evicted
    }

    private fun detach(chatId: String, subscription: Subscription) {
        buffers.computeIfPresent(chatId) { _, buffer -> buffer.apply { subscribers.remove(subscription) } }
    }

    /**
     * 대화 하나의 링 버퍼와 구독자 목록. 변경은 전부 [ConcurrentHashMap.compute] 안에서만
     * 일어나므로 별도 락이 없다 — 키 단위 직렬화를 맵에서 이미 사 온다. **밖에서 읽는 상태가
     * 하나도 없는 것이 그 성립 조건이다**: 필드를 새로 더할 때 `compute` 밖에서 읽을 생각이면
     * 읽는 자리를 `compute` 안으로 넣어야 한다.
     */
    private class ChatBuffer(createdAt: Instant) {
        private val events = ArrayDeque<AgentChatEvent>(MAX_BUFFERED_EVENTS)

        /**
         * 마지막 종료 프레임 **뒤**의 첫 자리. 새로 붙는 구독은 여기서부터 받는다.
         * 링에서 앞이 잘려 나가면 같이 줄어든다.
         */
        private var replayFrom = 0
        val subscribers = mutableSetOf<Subscription>()
        private var lastPublishedAt: Instant = createdAt

        fun append(event: AgentChatEvent, now: Instant, metrics: AgentChatMetrics) {
            events.addLast(event)
            if (events.size > MAX_BUFFERED_EVENTS) {
                events.removeFirst()
                replayFrom = (replayFrom - 1).coerceAtLeast(0)
                metrics.bufferEvicted(AgentChatMetrics.EVICT_REASON_OVERFLOW)
            }
            // 이 프레임까지가 지난 턴이다. 다음에 붙는 구독은 그 뒤부터 본다.
            if (event.name in STREAM_CLOSING_EVENTS) replayFrom = events.size
            lastPublishedAt = now
            subscribers.forEach { it.offer(event) }
        }

        fun attach(subscription: Subscription) {
            events.drop(replayFrom).forEach { subscription.offer(it) }
            subscribers += subscription
        }

        fun isIdleSince(threshold: Instant): Boolean = subscribers.isEmpty() && lastPublishedAt.isBefore(threshold)
    }

    /**
     * 구독 하나. 밀린 것과 실시간이 같은 큐로 온다.
     *
     * **큐가 링의 두 배인 이유**: 같은 크기면 꽉 찬 버퍼에 붙는 순간 밀린 512개가 큐를 통째로
     * 채워 **여유가 0이 된다.** 그 구독자가 첫 poll을 하기 전에 다음 이벤트가 하나만 발행돼도
     * 곧바로 버려지고, 그 번호는 영영 안 온다 — "밀린 것을 다 받았는데 그다음이 비어 있는"
     * 제일 헷갈리는 실패다.
     *
     * 그 뒤로도 못 따라가면 그 시점부터 버려진다 — **버리는 것 자체는 의도한 것이다.**
     * 붙어만 있고 안 읽는 연결이 힙을 무한히 먹는 쪽이 더 나쁘다. 버렸다는 사실은 지표로 남긴다.
     *
     * ★ **종료 프레임만은 안 버린다.** 그것을 버리면 펌프가 큐를 다 비우고도 끝났다는 신호를
     * 못 받아, 절대 상한(30분)까지 하트비트만 쏘며 매달린다. 자리가 없으면 **앞을 하나 버려서라도**
     * 넣는다 — 잃는 것은 이미 늦은 구독자의 옛 프레임 하나이고, 얻는 것은 스트림이 닫히는 것이다.
     */
    class Subscription internal constructor(
        private val metrics: AgentChatMetrics,
        private val onClose: (Subscription) -> Unit,
    ) : AutoCloseable {
        private val queue = ArrayBlockingQueue<AgentChatEvent>(MAX_BUFFERED_EVENTS * 2)

        internal fun offer(event: AgentChatEvent) {
            if (queue.offer(event)) return
            metrics.bufferEvicted(AgentChatMetrics.EVICT_REASON_LAG)
            if (event.name !in STREAM_CLOSING_EVENTS) return
            // 자리를 만들어서라도 넣는다. 실패하면(그 사이 다른 스레드가 채웠다면) 더 안 민다 —
            // 여기서 도는 것은 발행 스레드이고, 못 읽는 구독 하나 때문에 턴을 붙들 수 없다.
            queue.poll()
            queue.offer(event)
        }

        /** 다음 이벤트를 기다린다. [timeout] 안에 아무것도 안 오면 null — 호출부가 하트비트를 쏠 자리다. */
        fun poll(timeout: Duration): AgentChatEvent? = queue.poll(timeout.toMillis(), TimeUnit.MILLISECONDS)

        override fun close() = onClose(this)
    }

    companion object {
        /**
         * 대화 하나가 팬아웃으로 들고 있는 이벤트 상한. 넘으면 앞부터 버린다.
         *
         * **안 잰 값이다.** 지금 이 상한이 곧 「재접속이 닿는 거리」인데, 그것을 재려면
         * 「끊긴 브라우저가 다시 붙기까지 몇 프레임이 지나가나」를 알아야 하고 안 쟀다.
         * 앞자리를 채워 주는 이벤트 로그는 APP-485 것이라, 그때 이 값의 뜻이 「구독이 붙는
         * 순간과 그 뒤로 흐르는 것」으로 줄어든다.
         */
        const val MAX_BUFFERED_EVENTS = 512

        /**
         * 마지막 발행 이후 이만큼 조용하면 버린다. terminal 이벤트를 쐈다고 바로 안 비운다 —
         * 「답이 끝나는 순간 새로고침」이 제일 흔한 재접속이라, 바로 비우면 매끄러운 이어받기
         * 대신 히스토리 재조회가 된다. 5분 넘게 지난 재접속은 어차피 히스토리로 충분하다.
         */
        val BUFFER_RETENTION: Duration = Duration.ofMinutes(5)
    }
}
