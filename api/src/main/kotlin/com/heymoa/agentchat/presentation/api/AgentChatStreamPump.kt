package com.heymoa.agentchat.presentation.api

import com.heymoa.agentchat.application.AgentChatStreamReadPort
import com.heymoa.agentchat.application.AgentChatTurnRepository
import com.heymoa.agentchat.application.SettleAgentChatTurnHandler
import com.heymoa.agentchat.application.Settler
import com.heymoa.agentchat.application.dto.AgentChatEventNames
import com.heymoa.agentchat.application.dto.StreamFrame
import com.heymoa.agentchat.domain.AgentChatTurnStatus
import com.heymoa.shared.application.event.LoadBalancerDrainingEvent
import io.micrometer.core.instrument.Gauge
import io.micrometer.core.instrument.Metrics
import jakarta.servlet.http.HttpServletResponse
import org.slf4j.LoggerFactory
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.beans.factory.annotation.Value
import org.springframework.context.event.ContextClosedEvent
import org.springframework.context.event.EventListener
import org.springframework.core.Ordered
import org.springframework.core.annotation.Order
import org.springframework.stereotype.Component
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlin.random.Random

/**
 * 블로킹 `XREAD` 를 쓰지 않습니다. SSE 연결마다 Redis 커넥션을 물기 때문입니다.
 * 정산이 전송보다 먼저입니다. web 은 `message_end` 를 받자마자 히스토리를 다시 읽습니다.
 */
@Component
class AgentChatStreamPump(
    private val reader: AgentChatStreamReadPort,
    private val settleAgentChatTurnHandler: SettleAgentChatTurnHandler,
    private val turnRepository: AgentChatTurnRepository,
    private val heartbeatInterval: Duration,
    private val pollInterval: Duration,
    private val clock: Clock,
    private val random: Random,
) {
    @Autowired
    constructor(
        reader: AgentChatStreamReadPort,
        settleAgentChatTurnHandler: SettleAgentChatTurnHandler,
        turnRepository: AgentChatTurnRepository,
        @Value("\${agent-chat.turn-stream.heartbeat-interval:$DEFAULT_HEARTBEAT_INTERVAL}") heartbeatInterval: Duration,
        @Value("\${agent-chat.turn-stream.poll-interval:PT0.2S}") pollInterval: Duration,
        clock: Clock,
    ) : this(reader, settleAgentChatTurnHandler, turnRepository, heartbeatInterval, pollInterval, clock, Random.Default)

    private val log = LoggerFactory.getLogger(javaClass)

    @Volatile
    private var closeWindow: CloseWindow? = null

    private val open = AtomicInteger()

    val openStreams: Int
        get() = open.get()

    init {
        Gauge.builder("agentchat.stream.active") { open.get().toDouble() }
            .description("붙어 있는 agent 채팅 구독 수")
            .register(Metrics.globalRegistry)
    }

    private class CloseWindow(val from: Instant, val width: Duration)

    /** ALB 가 60초 뒤 한꺼번에 끊기 전에 흩어 닫습니다. */
    @EventListener(LoadBalancerDrainingEvent::class)
    fun onDraining() {
        if (closeWindow != null) return
        closeWindow = CloseWindow(clock.instant(), DRAINING_WINDOW)
        log.info("채팅 스트림 선제 종료 예약 완료: count={}, windowSeconds={}", open.get(), DRAINING_WINDOW.seconds)
    }

    /** 종료 드레인(`TranscriptionDrainScheduler.onShutdown`)이 호출 스레드를 최대 25초 막으므로 그보다 먼저 돌아야 합니다. 순서는 `@Order` 가 정합니다. */
    @Order(Ordered.LOWEST_PRECEDENCE - 1)
    @EventListener(ContextClosedEvent::class)
    fun onShutdown() {
        closeWindow = CloseWindow(clock.instant(), SHUTDOWN_WINDOW)
        log.info("채팅 스트림 선제 종료 예약 완료: count={}, windowSeconds={}", open.get(), SHUTDOWN_WINDOW.seconds)
    }

    fun run(chatId: String, turnId: String, after: String?, emitter: SseEmitter) {
        open.incrementAndGet()
        try {
            pump(chatId, turnId, after, emitter)
        } finally {
            open.decrementAndGet()
        }
    }

    private fun pump(chatId: String, turnId: String, after: String?, emitter: SseEmitter) {
        val closed = AtomicBoolean(false)
        emitter.onCompletion { closed.set(true) }
        emitter.onTimeout { closed.set(true) }
        emitter.onError { closed.set(true) }

        var cursor = after
        var lastSentAt = System.nanoTime()
        var window: CloseWindow? = null
        var deadline: Instant? = null
        while (!closed.get()) {
            val latest = closeWindow
            if (latest != null && latest !== window) {
                window = latest
                val mine = latest.from.plusMillis(random.nextLong(latest.width.toMillis() + 1))
                deadline = if (deadline == null || mine < deadline) mine else deadline
            }
            if (deadline != null && !clock.instant().isBefore(deadline)) {
                log.info("채팅 스트림 선제 종료 완료: chatId={}, turnId={}", chatId, turnId)
                runCatching { emitter.complete() }
                return
            }
            val frames = try {
                reader.range(turnId, cursor)
            } catch (e: Exception) {
                log.warn("턴 스트림 읽기 실패: chatId={}, turnId={}, exception={}", chatId, turnId, e.javaClass.simpleName)
                runCatching { emitter.complete() }
                return
            }
            for (frame in frames) {
                if (frame.name in AgentChatEventNames.SETTLING) {
                    runCatching { settleAgentChatTurnHandler.settle(chatId, turnId, Settler.PUMP) }
                        .onFailure {
                            log.warn(
                                "턴 정산 실패: chatId={}, turnId={}, exception={}",
                                chatId,
                                turnId,
                                it.javaClass.simpleName,
                            )
                        }
                }
                if (!send(emitter, frameOf(frame))) return
                cursor = frame.id
                lastSentAt = System.nanoTime()
                if (frame.name in AgentChatEventNames.STREAM_CLOSING) {
                    runCatching { emitter.complete() }
                    return
                }
            }
            if (frames.isNotEmpty()) continue
            if (Duration.ofNanos(System.nanoTime() - lastSentAt) >= heartbeatInterval) {
                if (closeIfSettled(chatId, turnId, emitter)) return
                if (!send(emitter, SseEmitter.event().comment("keepalive"))) return
                lastSentAt = System.nanoTime()
            }
            try {
                Thread.sleep(pollInterval.toMillis())
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
                return
            }
        }
    }

    private fun closeIfSettled(chatId: String, turnId: String, emitter: SseEmitter): Boolean {
        val (status, tail) = try {
            val status = turnRepository.findById(turnId)?.status
            if (status != null && !status.terminal && status != AgentChatTurnStatus.WAITING_APPROVAL) return false
            status to status?.let { reader.tail(turnId) }
        } catch (e: Exception) {
            log.warn("턴 상태 조회 실패: chatId={}, turnId={}, exception={}", chatId, turnId, e.javaClass.simpleName)
            return false
        }
        val closing = tail?.takeIf { it.name in AgentChatEventNames.STREAM_CLOSING }
        if (status == AgentChatTurnStatus.WAITING_APPROVAL && closing == null) return false
        closing?.let { send(emitter, frameOf(it)) }
        runCatching { emitter.complete() }
        return true
    }

    private fun send(emitter: SseEmitter, event: SseEmitter.SseEventBuilder): Boolean =
        runCatching { emitter.send(event) }.isSuccess

    /** `id:` 줄이 곧 커서입니다. 하트비트에 붙이면 브라우저 커서가 내용 없이 앞으로 밀립니다. */
    private fun frameOf(frame: StreamFrame): SseEmitter.SseEventBuilder =
        SseEmitter.event().id(frame.id).name(frame.name).data(frame.data)

    companion object {
        private val DRAINING_WINDOW: Duration = Duration.ofSeconds(10)

        private val SHUTDOWN_WINDOW: Duration = Duration.ofSeconds(2)

        const val DEFAULT_HEARTBEAT_INTERVAL = "PT10S"
    }
}

/**
 * nginx 가 이 SSE 응답을 버퍼에 모으지 않게 합니다. `Cache-Control` 은 건드리지 않습니다. 세팅하면 Spring Security 가 거는
 * `no-store` 가 지워집니다.
 */
internal fun HttpServletResponse.disableProxyBuffering() {
    setHeader("X-Accel-Buffering", "no")
}
