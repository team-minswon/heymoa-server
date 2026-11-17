package com.heymoa.common.infra.http

import io.micrometer.core.instrument.MeterRegistry
import org.springframework.http.client.ClientHttpResponse
import org.springframework.stereotype.Component
import java.net.URI

/** 나가는 호출을 상대(호스트)별·결과별로 셉니다. 레지스트리를 주입받는 것은 `management.metrics.enable` 접두사 차단이 주입 빈에만 걸려서입니다. */
@Component
class OutboundCallMetrics(private val registry: MeterRegistry) {
    fun record(uri: URI, response: ClientHttpResponse) = count(uri, OutboundOutcome.of(response))

    fun record(uri: URI, failure: Throwable) = count(uri, OutboundOutcome.of(failure))

    private fun count(uri: URI, outcome: OutboundOutcome) =
        registry.counter(CALLS, "target", targetOf(uri), "outcome", outcome.tag).increment()

    /** underscore 가 든 호스트명(compose 서비스명)은 `URI.host` 가 null 이라 authority 에서 자격증명과 포트를 떼어 씁니다. */
    private fun targetOf(uri: URI): String = uri.host
        ?: uri.rawAuthority?.substringAfterLast('@')?.substringBefore(':')
        ?: UNKNOWN_TARGET

    companion object {
        const val CALLS = "outbound.calls"
        const val UNKNOWN_TARGET = "unknown"
    }
}
