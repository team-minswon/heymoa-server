package com.heymoa.common.infra.http

import io.micrometer.core.instrument.MeterRegistry
import org.springframework.http.HttpHeaders
import org.springframework.http.HttpStatus
import org.springframework.http.client.ClientHttpResponse
import org.springframework.stereotype.Component
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.SocketTimeoutException
import java.net.URI
import java.net.UnknownHostException
import java.net.http.HttpConnectTimeoutException
import java.net.http.HttpTimeoutException

/**
 * 나가는 호출을 **상대별·결과별로** 셉니다.
 *
 * 로그는 이미 [OutboundHttpLoggingInterceptor] 가 남기고 있어 사고가 난 뒤에 세어 볼 수는
 * 있습니다. 없는 것은 **시계열**이고, 그래서 지금은 「어느 상대가 언제부터 얼마나 아픈가」에
 * 답할 수 없고 알람도 못 겁니다.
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
 * 상대는 **호스트까지**입니다. [OutboundHttpLoggingInterceptor.sanitize] 가 만드는 문자열에는
 * 경로가 붙어 있고 그중에는 `/jobs/{jobId}` 처럼 식별자가 든 것이 있어, 그대로 태그에 쓰면
 * 잡 하나마다 계열이 하나씩 늡니다. 경로는 계속 로그가 남깁니다.
 */
@Component
class OutboundCallMetrics(private val registry: MeterRegistry) {
    fun record(uri: URI, response: ClientHttpResponse) = count(uri, outcomeOf(response))

    fun record(uri: URI, failure: Throwable) = count(uri, outcomeOf(failure))

    private fun count(uri: URI, outcome: Outcome) =
        registry.counter(CALLS, "target", targetOf(uri), "outcome", outcome.tag).increment()

    /**
     * **한도를 4xx 에서 갈라냅니다.** 둘은 대응이 정반대인데 상대마다 알리는 방식이 다릅니다 —
     * pyannote 는 429, GitHub 은 403 이나 429 에 `Retry-After` 를 싣습니다. 그래서 상태 코드
     * 하나로는 못 가르고 헤더를 같이 봅니다.
     *
     * Linear 는 한도 초과를 **200 이 아닌 400 의 본문**으로 알립니다. 본문은 여기서 못 읽습니다 —
     * 읽으면 호출부가 못 읽습니다. 그 상대의 한도는 호출부가 판단할 일입니다.
     */
    private fun outcomeOf(response: ClientHttpResponse): Outcome {
        val status = response.statusCode.value()
        return when {
            status == HttpStatus.TOO_MANY_REQUESTS.value() -> Outcome.THROTTLED
            status >= HttpStatus.INTERNAL_SERVER_ERROR.value() -> Outcome.SERVER_ERROR
            status < HttpStatus.BAD_REQUEST.value() -> Outcome.SUCCESS
            response.headers.containsHeader(HttpHeaders.RETRY_AFTER) -> Outcome.THROTTLED
            else -> Outcome.CLIENT_ERROR
        }
    }

    /**
     * 원인 사슬을 훑습니다. 던져지는 것이 감싸인 예외일 수 있어서입니다.
     *
     * **연결을 먼저 봅니다** — [HttpConnectTimeoutException] 이 [HttpTimeoutException] 을
     * 상속하므로 순서를 뒤집으면 연결 타임아웃이 읽기 타임아웃으로 잡힙니다.
     *
     * 두 벌을 보는 이유는 이 저장소의 나가는 호출이 요청 factory 를 두 종류 쓰기 때문입니다.
     * JDK 쪽은 `java.net.http` 예외를, `SimpleClientHttpRequestFactory` 쪽은
     * [SocketTimeoutException] 을 냅니다.
     */
    private fun outcomeOf(failure: Throwable): Outcome {
        generateSequence(failure) { if (it.cause === it) null else it.cause }.forEach {
            when (it) {
                is HttpConnectTimeoutException,
                is ConnectException,
                is UnknownHostException,
                is NoRouteToHostException,
                -> return Outcome.CONNECT_FAILURE

                is HttpTimeoutException, is SocketTimeoutException -> return Outcome.TIMEOUT
            }
        }
        return Outcome.ERROR
    }

    /**
     * 호스트가 null 인 경우가 실제로 있습니다 — underscore 가 든 호스트명(compose 서비스명)에서
     * `URI.host` 가 null 입니다. 그때는 authority 에서 자격증명(`@` 앞)과 포트를 떼어 씁니다.
     */
    private fun targetOf(uri: URI): String = uri.host
        ?: uri.rawAuthority?.substringAfterLast('@')?.substringBefore(':')
        ?: UNKNOWN_TARGET

    enum class Outcome(val tag: String) {
        SUCCESS("success"),
        CLIENT_ERROR("client_error"),

        /** 상대가 「지금은 그만」이라고 한 것. 우리가 틀린 것이 아니다 */
        THROTTLED("throttled"),
        SERVER_ERROR("server_error"),
        TIMEOUT("timeout"),
        CONNECT_FAILURE("connect_failure"),

        /** 위 어디에도 안 들어간 것. 이 칸이 늘면 분류를 다시 본다 */
        ERROR("error"),
    }

    companion object {
        const val CALLS = "outbound.calls"
        const val UNKNOWN_TARGET = "unknown"
    }
}
