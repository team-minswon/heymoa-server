package com.heymoa.common.infra.http

import io.micrometer.core.instrument.MeterRegistry
import org.springframework.http.client.ClientHttpResponse
import org.springframework.stereotype.Component
import java.net.URI

/**
 * 나가는 호출을 **상대별·결과별로** 셉니다.
 *
 * 로그는 이미 [OutboundHttpLoggingInterceptor] 가 남기고 있어 사고가 난 뒤에 세어 볼 수는
 * 있습니다. 없는 것은 **시계열**이고, 그래서 지금은 「어느 상대가 언제부터 얼마나 아픈가」에
 * 답할 수 없고 알람도 못 겁니다.
 *
 * **차단기가 안 막는 자리를 이것이 막습니다.** 차단기는 [OutboundOutcome.CLIENT_ERROR] 로
 * 회로를 열지 않으므로, 우리 요청이 계속 틀리는 종류의 사고(APP-217 은 10시간 넘게 100%
 * 4xx 였습니다)는 여기서만 보입니다.
 *
 * ## 레지스트리를 주입받는 이유
 *
 * 이 저장소의 다른 커스텀 계측 셋은 `Metrics.globalRegistry` 를 직접 잡고, 그 이유를
 * 「주입받은 빈에 쓴 것은 위로 안 올라간다」로 적어 두었습니다. **그 설명은 사실이 아닙니다.**
 * 주입 빈에만 붙는 계측(커넥션 풀·로그 이벤트·프로세스 가동 시간)이 프로덕션에 도달하고
 * 있고, 직전 이슈가 주입 빈에 건 지표 필터가 같은 시점에 프로덕션 수집을 끊은 것이 인과
 * 증거입니다.
 *
 * 주입 빈을 고르는 이유는 도달 여부가 아니라 **손잡이**입니다. `management.metrics.enable`
 * 의 접두사 차단은 주입 빈에만 걸립니다. 전역에 직접 등록하면 이 카운터만 그 손잡이 밖에
 * 놓여, 계열 예산을 다툴 때 끌 수 없는 지표가 하나 생깁니다.
 *
 * ## 태그에 경로를 넣지 않습니다
 *
 * 상대는 **호스트까지**입니다. [OutboundHttpLoggingInterceptor] 가 로그에 쓰는 문자열에는
 * 경로가 붙어 있고 그중에는 `/jobs/{jobId}` 처럼 식별자가 든 것이 있어, 그대로 태그에 쓰면
 * 잡 하나마다 계열이 하나씩 늡니다. 경로는 계속 로그가 남깁니다.
 */
@Component
class OutboundCallMetrics(private val registry: MeterRegistry) {
    fun record(uri: URI, response: ClientHttpResponse) = count(uri, OutboundOutcome.of(response))

    fun record(uri: URI, failure: Throwable) = count(uri, OutboundOutcome.of(failure))

    private fun count(uri: URI, outcome: OutboundOutcome) =
        registry.counter(CALLS, "target", targetOf(uri), "outcome", outcome.tag).increment()

    /**
     * 호스트가 null 인 경우가 실제로 있습니다 — underscore 가 든 호스트명(compose 서비스명)에서
     * `URI.host` 가 null 입니다. 그때는 authority 에서 자격증명(`@` 앞)과 포트를 떼어 씁니다.
     */
    private fun targetOf(uri: URI): String = uri.host
        ?: uri.rawAuthority?.substringAfterLast('@')?.substringBefore(':')
        ?: UNKNOWN_TARGET

    companion object {
        const val CALLS = "outbound.calls"
        const val UNKNOWN_TARGET = "unknown"
    }
}
