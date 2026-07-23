package com.heymoa.agentchat.presentation.api

import org.springframework.web.servlet.mvc.method.annotation.SseEmitter
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * web 방향 SSE heartbeat 간격(초). 계약이 요구하는 것은 **간격 20초 이하**다 —
 * contracts/agent-chat.web-server.asyncapi.yml `info.description`,
 * contracts/agent-chat-flow.md "heartbeat" 행. upstream(heymoa-ai)의 keepalive는 server가
 * 소비하므로 web 구간은 따로 발행한다.
 */
internal const val HEARTBEAT_INTERVAL_SECONDS = 10L

/**
 * 중계가 도는 동안 emitter로 keepalive comment를 주기 발행하고, 중계가 끝나면(성공·실패 무관)
 * 타이머를 멈춘다. 두 챗 컨트롤러가 공유한다.
 *
 * upstream 입력 행에 얹지 않고 **독립 타이머**로 도는 이유: 도구 실행 지연·LLM 장고처럼 upstream이
 * 20초 넘게 조용한 구간은 계약이 보장하지 않는다. web 연결 유지는 upstream 사정과 독립이어야 한다.
 *
 * [block]에 넘기는 sink는 타이머와 같은 lock으로 직렬화된다 — `SseEmitter.send`는 thread-safe를
 * 보장하지 않는데 타이머 스레드와 중계 스레드가 같은 emitter에 쓰기 때문이다.
 */
internal fun <T> withHeartbeat(
    scheduler: ScheduledExecutorService,
    emitter: SseEmitter,
    cancelled: AtomicBoolean,
    block: (send: (String, String) -> Unit) -> T,
): T {
    val sendLock = Any()
    val heartbeat = scheduler.scheduleAtFixedRate(
        {
            runCatching { synchronized(sendLock) { emitter.send(SseEmitter.event().comment("keepalive")) } }
                .onFailure {
                    // 전송 실패 = 클라이언트가 끊겼다. 취소 신호를 세우면 중계가 다음 입력 행에서
                    // 스스로 끝난다. 여기서 던지면 scheduleAtFixedRate 계약상 이후 실행이 멈춘다.
                    cancelled.set(true)
                    throw it
                }
        },
        HEARTBEAT_INTERVAL_SECONDS,
        HEARTBEAT_INTERVAL_SECONDS,
        TimeUnit.SECONDS,
    )
    return try {
        block { name, data -> synchronized(sendLock) { emitter.send(SseEmitter.event().name(name).data(data)) } }
    } finally {
        heartbeat.cancel(false)
    }
}
