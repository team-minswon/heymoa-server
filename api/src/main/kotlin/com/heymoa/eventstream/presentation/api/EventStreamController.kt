package com.heymoa.eventstream.presentation.api

import com.heymoa.agentchat.presentation.api.disableProxyBuffering
import com.heymoa.common.presentation.api.security.UserPrincipal
import com.heymoa.shared.infra.UserEventStreamProperties
import jakarta.servlet.http.HttpServletResponse
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.http.MediaType
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.RestController
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter
import java.time.Duration

/**
 * 사용자 단위 이벤트 스트림 (APP-1331). 「무엇이 바뀌었는지」만 알리고 값은 REST 로 다시 읽게 한다.
 *
 * `user-event-stream.enabled` 가 꺼져 있으면 이 경로가 없다(404). web 은 404 를 「서버가 모른다」로 읽고 지금 간격의 폴링을
 * 유지한다. 상한 검사는 스트림을 열기 전이라 상태 코드로 거절한다 — 헤더를 쓴 뒤에는 못 낸다.
 */
@RestController
@ConditionalOnProperty("user-event-stream.enabled", havingValue = "true")
class EventStreamController(
    private val registry: EventStreamRegistry,
    private val properties: UserEventStreamProperties,
) {
    @GetMapping("/v1/events", produces = [MediaType.TEXT_EVENT_STREAM_VALUE])
    fun subscribe(@AuthenticationPrincipal principal: UserPrincipal, response: HttpServletResponse): SseEmitter {
        // 좀비 연결 회수용 절대 상한이다. 정상 수명은 레지스트리가 정하고 스스로 닫는다
        val emitter =
            SseEmitter(properties.maxLifetime.plus(properties.maxLifetimeJitter).plus(EMITTER_SLACK).toMillis())
        registry.open(principal.userId, principal.tokenExpiresAt, emitter)
        response.disableProxyBuffering()
        return emitter
    }

    private companion object {
        val EMITTER_SLACK: Duration = Duration.ofMinutes(1)
    }
}
