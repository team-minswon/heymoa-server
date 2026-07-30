package com.heymoa.common.infra.http

import org.slf4j.LoggerFactory
import org.springframework.http.HttpRequest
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
class OutboundHttpLoggingInterceptor : ClientHttpRequestInterceptor {
    private val log = LoggerFactory.getLogger(javaClass)

    override fun intercept(
        request: HttpRequest,
        body: ByteArray,
        execution: ClientHttpRequestExecution,
    ): ClientHttpResponse {
        val target = sanitize(request.uri)
        val startedAt = System.nanoTime()
        log.info("외부 호출 시작: method={}, target={}", request.method, target)
        try {
            val response = execution.execute(request, body)
            // 스트리밍(SSE)에서는 본문이 아직 안 끝났습니다. 이 시각은 첫 응답이 온 시점입니다.
            log.info(
                "외부 호출 응답 수신: method={}, target={}, status={}, elapsedMs={}",
                request.method,
                target,
                response.statusCode.value(),
                elapsedMs(startedAt),
            )
            return response
        } catch (exception: Exception) {
            // 상태 코드조차 못 받은 경우다. 예상 못 한 실패가 아니라 외부 장애라 WARN이고,
            // 스택은 붙이지 않는다 — 호출부가 감싼 예외에서 이미 나온다.
            log.warn(
                "외부 호출 실패: method={}, target={}, elapsedMs={}, reason={}",
                request.method,
                target,
                elapsedMs(startedAt),
                exception.javaClass.simpleName,
            )
            throw exception
        }
    }

    private fun elapsedMs(startedAt: Long): Long = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startedAt)

    /**
     * host와 path만 남깁니다. **query와 userinfo를 남기지 않습니다** — OAuth·토큰 교환 경로에
     * 자격증명이 실려 올 수 있고, rule `logging`이 시크릿을 남기지 못하게 합니다.
     */
    private fun sanitize(uri: URI): String = buildString {
        uri.host?.let {
            append(it)
            if (uri.port != -1) append(':').append(uri.port)
        }
        append(uri.rawPath ?: "")
    }
}
