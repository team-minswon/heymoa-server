package com.heymoa.agentchat.presentation.api

import com.heymoa.agentchat.application.AgentChatEventBuffer
import com.heymoa.agentchat.application.dto.AgentChatEvent
import com.heymoa.agentchat.application.dto.STREAM_CLOSING_EVENTS
import jakarta.servlet.http.HttpServletResponse
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter
import java.time.Duration

/**
 * web 방향 SSE heartbeat 간격. 계약이 요구하는 것은 **간격 20초 이하**다.
 * upstream(heymoa-ai)의 keepalive는 server가 소비하므로 web 구간은 따로 발행한다.
 */
internal val HEARTBEAT_INTERVAL: Duration = Duration.ofSeconds(10)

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
 *
 * 이어받기로 열린 스트림은 [replay]를 **먼저** 쏘고 그 뒤 실시간을 잇는다. [drainThrough]
 * 이하는 큐에서 나와도 버린다 — 구독이 재생보다 먼저 붙으므로 큐에는 브라우저의 낡은
 * 커서부터가 이미 차 있고, 안 버리면 겹치는 만큼 **답의 꼬리가 두 벌** 그려진다.
 *
 * [keepOpen]이 거짓이면 재생만 하고 닫는다. **도는 턴이 없는데 열어 두면** 화면의 재연결
 * 타이머가 주기마다 빈 스트림을 다시 연다.
 */
internal fun pump(
    subscription: AgentChatEventBuffer.Subscription,
    emitter: SseEmitter,
    replay: List<AgentChatEvent> = emptyList(),
    drainThrough: Long = Long.MIN_VALUE,
    keepOpen: Boolean = true,
    // 검사만 줄인다. **유휴 하트비트가 실제로 나가는지**를 보려면 10초를 기다릴 수 없다 —
    // `origin/dev` 에는 `SseHeartbeatTest` 가 그 행동을 봤는데, 하트비트를 이 pump 안으로
    // 옮기면서 그 검사가 **대체 없이 사라졌다.**
    heartbeatInterval: Duration = HEARTBEAT_INTERVAL,
) {
    subscription.use {
        // 재생이 먼저다. 구독은 이미 붙어 있고, 겹치는 것은 아래 드레인이 버린다.
        for (event in replay) {
            if (runCatching { emitter.send(frameOf(event)) }.isFailure) return
            if (event.name in STREAM_CLOSING_EVENTS) {
                emitter.complete()
                return
            }
        }
        // **도는 턴이 없으면 밀린 것만 주고 닫는다.** 열어 두면 화면의 재연결 타이머가
        // 주기마다 빈 스트림을 다시 연다.
        if (!keepOpen) {
            // ★ **닫기 전에 큐에 이미 들어온 것을 비운다.** 릴레이는 턴을 **먼저 굳히고**
            // terminal 을 나중에 쏘므로(발행권을 그때 얻어야 한다), 로그를 읽은 직후 상태
            // 조회가 이미 확정을 보는 순간이 있다. 그 틈의 꼬리가 큐에 들어오는데 그냥 닫으면
            // 브라우저가 **terminal 없이 EOF** 를 받아 한 번 더 붙어야 한다.
            //
            // **기다리지 않는다.** 있는 것만 비운다 — 여기서 기다리면 「밀린 것만 주고 닫는다」가
            // 무너져 유휴 대화가 하트비트 주기만큼 열려 있게 된다.
            while (true) {
                val tail = it.poll(Duration.ZERO) ?: break
                if (tail.seq <= drainThrough) continue
                if (runCatching { emitter.send(frameOf(tail)) }.isFailure) return
            }
            emitter.complete()
            return
        }
        while (true) {
            val event = it.poll(heartbeatInterval)
            // **재생이 이미 덮은 번호를 버린다.** 구독이 재생보다 먼저 붙으므로 큐에는
            // 브라우저의 낡은 커서부터가 차 있고, 안 버리면 답의 꼬리가 두 벌 그려진다.
            if (event != null && event.seq <= drainThrough) continue
            val sent = runCatching { emitter.send(frameOf(event)) }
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
 * 프레임 하나를 짓는다. **분기가 여기 하나로 모여 있는 것이 요점이다** — 번호 붙이기를
 * 호출부에 두면 하트비트에도 붙이는 실수가 언젠가 들어오고, 그때 브라우저 커서가 내용 없이
 * 앞으로 밀려 **재연결이 빈 구간을 이미 받은 것으로 친다.**
 *
 * `null` 은 「[HEARTBEAT_INTERVAL] 동안 아무것도 없었다」는 뜻이고, 그 프레임은 SSE 주석이라
 * 번호도 로그 자리도 안 먹는다.
 */
internal fun frameOf(event: AgentChatEvent?): SseEmitter.SseEventBuilder = if (event == null) {
    SseEmitter.event().comment("keepalive")
} else {
    // `id:` 줄이 곧 커서다. 브라우저는 재연결할 때 이 값을 그대로 돌려준다.
    SseEmitter.event().id(event.seq.toString()).name(event.name).data(event.data)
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
