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
 * 턴 스트림을 폴링해 emitter 로 옮긴다. 스레드 하나가 emitter 하나만 쓴다 — 그래서 락이 없다.
 *
 * 블로킹 `XREAD` 를 안 쓴다. SSE 연결마다 Redis 커넥션을 물기 때문이다. 200ms 폴링은 사람 눈에 안 보인다.
 *
 * 정산이 전송보다 먼저다. web 은 `message_end` 를 받자마자 히스토리를 다시 읽는다 — 그 조회가 정산보다
 * 먼저 돌면 DB 에도 화면에도 답이 없는 순간이 생긴다. 정산이 던져도 프레임은 보낸다. 워치독이 다시 한다.
 *
 * 끊긴 연결이 턴을 죽이지 않는다. `send` 가 실패하면 이 펌프만 나간다. ai 는 계속 쓰고 브라우저는 다시 붙는다.
 *
 * 나가는 길은 둘이다 — 종료 프레임을 보거나, 조용한 채로 턴이 굳은 것을 보거나([closeIfSettled]).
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

    /** 먼저 닫을 창. 펌프마다 이 창 안에서 제 기한을 뽑아 스스로 닫는다 — 다른 스레드가 닫으면 send 와 겹친다. */
    @Volatile
    private var closeWindow: CloseWindow? = null

    private val open = AtomicInteger()

    /** 붙어 있는 구독 수. 여기가 차서 거부되는 것은 503일 뿐 턴은 계속 돈다. */
    val openStreams: Int
        get() = open.get()

    init {
        Gauge.builder("agentchat.stream.active") { open.get().toDouble() }
            .description("붙어 있는 agent 채팅 구독 수")
            .register(Metrics.globalRegistry)
    }

    private class CloseWindow(val from: Instant, val width: Duration)

    /** ALB 가 60초 뒤 한꺼번에 끊기 전에 흩어 닫는다. 끝 프레임이 없으면 web 이 곧바로 다시 붙고 ALB 가 새 태스크로 보낸다. */
    @EventListener(LoadBalancerDrainingEvent::class)
    fun onDraining() {
        if (closeWindow != null) return
        closeWindow = CloseWindow(clock.instant(), DRAINING_WINDOW)
        log.info("채팅 스트림 선제 종료 예약 완료: count={}, windowSeconds={}", open.get(), DRAINING_WINDOW.seconds)
    }

    /**
     * draining 을 못 봤거나 아직 남은 스트림. graceful shutdown 이 한꺼번에 끊기 전에 짧은 창으로 흩는다.
     * 종료 드레인([com.heymoa.transcription.presentation.scheduler.TranscriptionDrainScheduler.onShutdown])이 호출 스레드를
     * 최대 25초 막으므로 이 예약이 그보다 먼저여야 한다. 실행 순서는 빈 등록 순서가 아니라 `@Order` 가 정한다.
     */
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
                // web 이 재접속한다. 붙들고 있어 봐야 같은 예외다.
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

    /**
     * 조용한데 턴이 이미 굳었으면 더 올 것이 없다. 닫았으면 true.
     *
     * 그런 자리가 둘이다 — 히스토리 GET 이 구간의 마지막 프레임을 커서로 주므로 그 커서로 다시
     * 붙으면 뒤가 비어 있고, 정산은 종료 프레임을 커밋 뒤에 써서 그 쓰기가 실패하면
     * 프레임이 영영 없다. 후자는 그 시점에 턴이 이미 terminal 이라 워치독도 안 본다.
     *
     * 꼬리가 종료 프레임이면 커서 앞이라도 한 번 더 보낸다 — web 은 그것을 봐야 히스토리를 다시 읽는다.
     * 없으면 그냥 닫고, web 이 재접속했다가 `reconcile` 로 푼다.
     *
     * 굳은 것과 같은 자리가 둘 더 있다 — 승인 카드가 꼬리인 승인 대기(사람이 답할 때까지 더 올 것이 없다)와,
     * 행이 없는 턴(ai 가 두 번 다 자리 없음이라 server 가 지웠다). 둘 다 안 닫으면 절대 상한 30분까지 매달린다.
     *
     * 하트비트 주기에만 본다. 그 시각이 곧 「이만큼 조용했다」라 노브를 하나 더 두지 않는다.
     * 굳은 것을 못 봤으면 계속 연다 — 조회 한 번 실패로 도는 스트림을 닫으면 답이 화면에서 사라진다.
     */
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

    /** 전송 실패 = 브라우저가 끊겼다. 조용히 나간다. */
    private fun send(emitter: SseEmitter, event: SseEmitter.SseEventBuilder): Boolean =
        runCatching { emitter.send(event) }.isSuccess

    /** `id:` 줄이 곧 커서다. 하트비트에는 안 붙는다 — 붙이면 브라우저 커서가 내용 없이 앞으로 밀린다. */
    private fun frameOf(frame: StreamFrame): SseEmitter.SseEventBuilder =
        SseEmitter.event().id(frame.id).name(frame.name).data(frame.data)

    companion object {
        private val DRAINING_WINDOW: Duration = Duration.ofSeconds(10)

        /** SIGTERM 뒤 graceful shutdown(열린 SSE 가 있으면 20초) 안에서 끝나야 한다. */
        private val SHUTDOWN_WINDOW: Duration = Duration.ofSeconds(2)

        /** 계약이 요구하는 것은 20초 이하다. */
        const val DEFAULT_HEARTBEAT_INTERVAL = "PT10S"
    }
}

/**
 * 리버스 프록시가 이 SSE 응답을 버퍼링하지 않게 한다.
 *
 * nginx 는 기본으로 업스트림 응답을 버퍼에 모았다가 내보낸다. `X-Accel-Buffering: no` 가 그 응답만 예외로 만든다.
 * `Cache-Control` 은 건드리지 않는다. 세팅하면 Spring Security 가 거는 `no-store` 가 지워진다.
 */
internal fun HttpServletResponse.disableProxyBuffering() {
    setHeader("X-Accel-Buffering", "no")
}
