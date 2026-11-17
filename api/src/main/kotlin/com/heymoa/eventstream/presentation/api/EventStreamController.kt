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

/** 기능이 꺼져 있으면 이 경로가 없고(404) web 은 지금 간격의 폴링을 유지합니다. 상한 검사는 헤더를 쓰기 전이라 상태 코드로 거절합니다. */
@RestController
@ConditionalOnProperty("user-event-stream.enabled", havingValue = "true")
class EventStreamController(
    private val registry: EventStreamRegistry,
    private val properties: UserEventStreamProperties,
) {
    @GetMapping("/v1/events", produces = [MediaType.TEXT_EVENT_STREAM_VALUE])
    fun subscribe(@AuthenticationPrincipal principal: UserPrincipal, response: HttpServletResponse): SseEmitter {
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
