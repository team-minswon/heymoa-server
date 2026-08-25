package com.heymoa.agentchat.presentation.api

import com.heymoa.agentchat.application.AgentChatEventBuffer
import jakarta.servlet.http.HttpServletResponse
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter
import java.time.Duration

/**
 * web 방향 SSE heartbeat 간격. 계약이 요구하는 것은 **간격 20초 이하**다.
 * upstream(heymoa-ai)의 keepalive는 server가 소비하므로 web 구간은 따로 발행한다.
 */
internal val HEARTBEAT_INTERVAL: Duration = Duration.ofSeconds(10)

/**
 * 스트림을 **닫는** 프레임. 이것을 받으면 emitter를 완료한다.
 *
 * `tool_approval_request`는 아직 여기 없다 — 승인이 턴을 세우고 재개가 새 스트림을 여는 것은
 * APP-487이고, 지금은 승인 프레임도 같은 스트림 안에서 흘러간다.
 */
internal val STREAM_CLOSING_EVENTS = setOf("message_end", "turn_failed", "turn_cancelled")

/**
 * 구독에서 프레임을 꺼내 emitter로 옮긴다. **스레드 하나가 emitter 하나만 쓴다** —
 * 그래서 락이 없다.
 *
 * 예전에는 독립 타이머가 keepalive를 쏘고 중계 스레드가 본문을 써서 둘이 같은 emitter를
 * 만졌고, 그 때문에 `synchronized` 가 필요했다. 이제 하트비트도 여기서 나간다:
 * [AgentChatEventBuffer.Subscription.poll] 이 시간 안에 아무것도 못 주면 그것이 곧
 * 「조용하다」는 뜻이라, 그 자리에서 comment 한 줄을 쏜다.
 *
 * **끊긴 연결이 턴을 죽이지 않는다.** `send` 가 실패하면 이 구독만 닫고 나간다 — 릴레이는
 * 자기 버퍼에 계속 발행하고, 브라우저가 다시 붙으면 이어받는다.
 */
internal fun pump(subscription: AgentChatEventBuffer.Subscription, emitter: SseEmitter) {
    subscription.use {
        while (true) {
            val event = it.poll(HEARTBEAT_INTERVAL)
            val sent = runCatching {
                if (event == null) {
                    emitter.send(SseEmitter.event().comment("keepalive"))
                } else {
                    emitter.send(SseEmitter.event().name(event.name).data(event.data))
                }
            }
            // 전송 실패 = 브라우저가 끊겼다. 구독만 접고 나간다.
            if (sent.isFailure) return
            if (event != null && event.name in STREAM_CLOSING_EVENTS) {
                emitter.complete()
                return
            }
        }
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
