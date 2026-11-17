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

        val response = try {
            execution.execute(request, body)
        } catch (exception: Exception) {
            metrics.record(request.uri, exception)
            log.warn(
                "외부 호출 실패: method={}, target={}, elapsedMs={}, exception={}",
                request.method,
                target,
                elapsedMs(startedAt),
                exception.javaClass.simpleName,
            )
            throw exception
        }

        // `statusCode` 가 상태 줄을 지금 읽습니다(`SimpleClientHttpRequestFactory`). 여기서 read timeout 이 나면 바깥 RestClient 가 응답을 못
        // 받아 닫지 못하므로 우리가 닫습니다
        val status = try {
            response.statusCode.value()
        } catch (exception: Exception) {
            response.close()
            metrics.record(request.uri, exception)
            log.warn(
                "외부 호출 상태 줄 수신 실패: method={}, target={}, elapsedMs={}, exception={}",
                request.method,
                target,
                elapsedMs(startedAt),
                exception.javaClass.simpleName,
            )
            throw exception
        }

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

    private fun elapsedMs(startedAt: Long): Long = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startedAt)

    private fun sanitize(uri: URI): String = buildString {
        // `host` 는 underscore 가 든 호스트명에서 null 이라 authority 로 폴백하고 `@` 앞 자격증명을 떼어 냅니다
        val authority = uri.host ?: uri.rawAuthority?.substringAfterLast('@')
        authority?.let {
            append(it)
            if (uri.host != null && uri.port != -1) append(':').append(uri.port)
        }
        append(uri.rawPath ?: "")
    }
}
