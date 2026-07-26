package com.heymoa.agentchat.presentation.api

import jakarta.servlet.http.HttpServletResponse
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * web 방향 SSE heartbeat 간격(초). 계약이 요구하는 것은 **간격 20초 이하**다 —
 * contracts/asyncapi-web-server.yml `info.description`,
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

/**
 * 리버스 프록시가 이 SSE 응답을 버퍼링하지 않게 한다 (APP-229).
 *
 * **nginx는 기본으로 업스트림 응답을 버퍼(4~8KB)에 모았다가 내보낸다.** 챗봇 답변이 그 크기
 * 안에 들어가면 끝날 때까지 아무것도 안 나가서, 토큰이 흐르지 않고 통째로 도착한다.
 * `X-Accel-Buffering: no`가 그 응답만 예외로 만든다 — nginx가 읽고 지우므로 브라우저에는
 * 안 보인다.
 *
 * 프로덕션 nginx의 `location /`에도 `proxy_buffering off`가 걸려 있다. **중복이 아니라 이중
 * 안전장치다** — nginx 설정은 어느 레포에도 없어서 EC2를 재생성하면 사라진다. 이 헤더는
 * 배포와 함께 따라온다.
 *
 * **`Cache-Control`은 건드리지 않는다.** 여기서 `no-cache`를 세팅하면 Spring Security가 인증
 * 응답에 거는 `no-cache, no-store, max-age=0, must-revalidate`를 덮어써서 `no-store`가 사라진다.
 * 채팅 본문이 캐시에 저장될 수 있게 되므로, 스트리밍을 고치려다 보안 기본값을 낮추는 셈이다.
 */
internal fun HttpServletResponse.disableProxyBuffering() {
    setHeader("X-Accel-Buffering", "no")
}
