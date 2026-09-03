package com.heymoa.agentchat.presentation.api

import com.heymoa.agentchat.application.SettleAgentChatTurnHandler
import com.heymoa.agentchat.application.dto.SETTLING_EVENTS
import com.heymoa.agentchat.application.dto.STREAM_CLOSING_EVENTS
import com.heymoa.agentchat.application.dto.StreamFrame
import com.heymoa.agentchat.infra.redis.AgentChatStreamReader
import jakarta.servlet.http.HttpServletResponse
import org.slf4j.LoggerFactory
import org.springframework.beans.factory.annotation.Value
import org.springframework.stereotype.Component
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter
import java.time.Duration
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 턴 스트림을 폴링해 emitter 로 옮긴다. **스레드 하나가 emitter 하나만 쓴다** — 그래서 락이 없다.
 *
 * 블로킹 `XREAD` 를 안 쓴다. SSE 연결마다 Redis 커넥션을 물기 때문이다. 200ms 폴링은 사람 눈에 안 보인다.
 *
 * **정산이 전송보다 먼저다.** web 은 `message_end` 를 받자마자 히스토리를 다시 읽는다 — 그 조회가 정산보다
 * 먼저 돌면 DB 에도 화면에도 답이 없는 순간이 생긴다. 정산이 던져도 프레임은 보낸다. 워치독이 다시 한다.
 *
 * **끊긴 연결이 턴을 죽이지 않는다.** `send` 가 실패하면 이 펌프만 나간다. ai 는 계속 쓰고 브라우저는 다시 붙는다.
 */
@Component
class AgentChatStreamPump(
    private val reader: AgentChatStreamReader,
    private val settleAgentChatTurnHandler: SettleAgentChatTurnHandler,
    @Value("\${agent-chat.turn-stream.heartbeat-interval:PT10S}") private val heartbeatInterval: Duration,
    @Value("\${agent-chat.turn-stream.poll-interval:PT0.2S}") private val pollInterval: Duration,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    fun run(chatId: String, turnId: String, after: String?, emitter: SseEmitter) {
        val closed = AtomicBoolean(false)
        emitter.onCompletion { closed.set(true) }
        emitter.onTimeout { closed.set(true) }
        emitter.onError { closed.set(true) }

        var cursor = after
        var lastSentAt = System.nanoTime()
        while (!closed.get()) {
            val frames = try {
                reader.range(turnId, cursor)
            } catch (e: Exception) {
                // web 이 재접속한다. 붙들고 있어 봐야 같은 예외다.
                log.warn("턴 스트림을 읽지 못해 닫습니다: chatId={}, turnId={}, reason={}", chatId, turnId, e.javaClass.simpleName)
                runCatching { emitter.complete() }
                return
            }
            for (frame in frames) {
                if (frame.name in SETTLING_EVENTS) {
                    runCatching { settleAgentChatTurnHandler.settle(chatId, turnId) }
                        .onFailure {
                            log.warn(
                                "정산에 실패했지만 프레임은 보냅니다: chatId={}, turnId={}, reason={}",
                                chatId,
                                turnId,
                                it.javaClass.simpleName,
                            )
                        }
                }
                if (!send(emitter, frameOf(frame))) return
                cursor = frame.id
                lastSentAt = System.nanoTime()
                if (frame.name in STREAM_CLOSING_EVENTS) {
                    runCatching { emitter.complete() }
                    return
                }
            }
            if (frames.isNotEmpty()) continue
            if (Duration.ofNanos(System.nanoTime() - lastSentAt) >= heartbeatInterval) {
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

    /** 전송 실패 = 브라우저가 끊겼다. 조용히 나간다. */
    private fun send(emitter: SseEmitter, event: SseEmitter.SseEventBuilder): Boolean =
        runCatching { emitter.send(event) }.isSuccess

    /** `id:` 줄이 곧 커서다. 하트비트에는 안 붙는다 — 붙이면 브라우저 커서가 내용 없이 앞으로 밀린다. */
    private fun frameOf(frame: StreamFrame): SseEmitter.SseEventBuilder =
        SseEmitter.event().id(frame.id).name(frame.name).data(frame.data)

    companion object {
        /** 계약이 요구하는 것은 **20초 이하**다. */
        val DEFAULT_HEARTBEAT_INTERVAL: Duration = Duration.ofSeconds(10)
    }
}

/**
 * 리버스 프록시가 이 SSE 응답을 버퍼링하지 않게 한다 (APP-229).
 *
 * nginx 는 기본으로 업스트림 응답을 버퍼에 모았다가 내보낸다. `X-Accel-Buffering: no` 가 그 응답만 예외로 만든다.
 * **`Cache-Control` 은 건드리지 않는다.** 세팅하면 Spring Security 가 거는 `no-store` 가 지워진다.
 */
internal fun HttpServletResponse.disableProxyBuffering() {
    setHeader("X-Accel-Buffering", "no")
}
