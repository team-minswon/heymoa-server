package com.heymoa.common.infra.http

import org.slf4j.LoggerFactory
import org.springframework.http.HttpRequest
import org.springframework.http.HttpStatus
import org.springframework.http.client.ClientHttpRequestExecution
import org.springframework.http.client.ClientHttpRequestInterceptor
import org.springframework.http.client.ClientHttpResponse
import org.springframework.stereotype.Component
import java.net.URI
import java.util.concurrent.TimeUnit

/**
 * 외부 HTTP 호출의 경계를 남깁니다.
 *
 * 프로덕션이 깨진 자리가 전부 외부 호출이었습니다 — APP-217은 `HeymoaAiApi`가 10시간 동안 100%
 * 실패하는 내내 로그가 0줄이었습니다.
 *
 * **클라이언트마다 로거를 두지 않고 인터셉터 하나로 모읍니다.** `HeymoaAiApi`는 Spring HTTP
 * Interface(선언형)라 구현 본문이 없어 로거를 넣을 자리가 아예 없고, 나머지 셋도 같은
 * auto-config된 `RestClient.Builder`를 받으므로 여기 한 곳이면 넷이 덮입니다. 앞으로 생기는
 * 클라이언트도 공짜로 걸립니다.
 *
 * 도메인 식별자(`noteId`·`analysisId`)는 여기서 알 수 없습니다 — 호출부(application 계층)가
 * 남기고, 요청 상관관계는 `MdcRequestFilter`의 `requestId`가 잇습니다.
 */
@Component
class OutboundHttpLoggingInterceptor(private val metrics: OutboundCallMetrics) : ClientHttpRequestInterceptor {
    private val log = LoggerFactory.getLogger(javaClass)

    override fun intercept(
        request: HttpRequest,
        body: ByteArray,
        execution: ClientHttpRequestExecution,
    ): ClientHttpResponse {
        val target = sanitize(request.uri)
        val startedAt = System.nanoTime()
        log.info("외부 호출 시작: method={}, target={}", request.method, target)

        // 실패를 한 번만 남기려고 두 단계를 갈라 잡습니다. 하나의 try로 묶으면 안쪽에서 던진
        // 것을 바깥 catch가 또 잡아 같은 실패가 두 줄로 남습니다.
        val response = try {
            execution.execute(request, body)
        } catch (exception: Exception) {
            // 예상 못 한 실패가 아니라 외부 장애라 WARN이고, 스택은 붙이지 않습니다 —
            // 호출부가 감싼 예외에서 이미 나옵니다 (APP-206).
            metrics.record(request.uri, exception)
            warnFailure("외부 호출 실패", request, target, startedAt, exception)
            throw exception
        }

        // `statusCode`가 상태 줄을 **지금** 읽습니다(`SimpleClientHttpRequestFactory`).
        // upstream이 상태 줄을 안 보내면 여기서 read timeout이 터지는데, 그때 응답은 이미
        // 만들어졌지만 바깥 RestClient는 받지 못해 닫아 주지 못합니다 — 우리가 닫아야
        // 커넥션이 누적되지 않습니다.
        val status = try {
            response.statusCode.value()
        } catch (exception: Exception) {
            response.close()
            metrics.record(request.uri, exception)
            warnFailure("외부 호출 상태 줄 수신 실패", request, target, startedAt, exception)
            throw exception
        }

        // `elapsedMs`가 아니라 `headerElapsedMs`입니다. 스트리밍(SSE)에서 본문은 아직 안
        // 끝났고, 실측으로 3.8초 스트림이 `11ms`로 찍혔습니다 — 실제 소요의 0.3%입니다.
        // 스트림 수명은 인터셉터가 덮을 수 없으니 이름으로 오해를 없앱니다.
        // 의존 서비스의 4xx·5xx는 WARN입니다. 지금은 호출부가 각자 WARN을 남기지만, 앞으로
        // 붙는 클라이언트는 그것이 없어도 장애가 보여야 합니다 — 그게 APP-217의 재발 형태입니다.
        metrics.record(request.uri, response)

        val line = "외부 호출 응답 수신: method={}, target={}, status={}, headerElapsedMs={}"
        val elapsed = elapsedMs(startedAt)
        if (status >= HttpStatus.BAD_REQUEST.value()) {
            log.warn(line, request.method, target, status, elapsed)
        } else {
            log.info(line, request.method, target, status, elapsed)
        }
        return response
    }

    private fun warnFailure(
        what: String,
        request: HttpRequest,
        target: String,
        startedAt: Long,
        exception: Exception,
    ) = log.warn(
        "$what: method={}, target={}, elapsedMs={}, reason={}",
        request.method,
        target,
        elapsedMs(startedAt),
        exception.javaClass.simpleName,
    )

    private fun elapsedMs(startedAt: Long): Long = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startedAt)

    /**
     * host와 path만 남깁니다. **query와 userinfo를 남기지 않습니다** — OAuth·토큰 교환 경로에
     * 자격증명이 실려 올 수 있고, rule `logging`이 시크릿을 남기지 못하게 합니다.
     */
    private fun sanitize(uri: URI): String = buildString {
        // `host`는 underscore가 든 호스트명(compose 서비스명)에서 null을 돌려줍니다. 그러면
        // path만 남아 상대 URI와 구별되지 않으므로 authority로 폴백하고, 거기서 userinfo를
        // 떼어 냅니다 — `@` 앞이 자격증명입니다.
        val authority = uri.host ?: uri.rawAuthority?.substringAfterLast('@')
        authority?.let {
            append(it)
            if (uri.host != null && uri.port != -1) append(':').append(uri.port)
        }
        append(uri.rawPath ?: "")
    }
}
