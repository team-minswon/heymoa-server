package com.heymoa.billing.infra

import com.heymoa.common.infra.http.OutboundCallMetrics
import com.heymoa.common.infra.http.OutboundHttpLoggingInterceptor
import io.opentelemetry.api.trace.Span
import io.opentelemetry.api.trace.SpanContext
import io.opentelemetry.api.trace.TraceFlags
import io.opentelemetry.api.trace.TraceState
import io.opentelemetry.context.Context
import org.slf4j.LoggerFactory
import org.springframework.http.HttpRequest
import org.springframework.http.HttpStatus
import org.springframework.http.client.ClientHttpRequestExecution
import org.springframework.http.client.ClientHttpRequestInterceptor
import org.springframework.http.client.ClientHttpResponse
import org.springframework.web.client.RestClient
import java.util.concurrent.TimeUnit

/**
 * PG 호출은 공용 경계 로그 대신 이것을 겁니다. 나이스페이 경로에 빌링키가 실려 경로는 템플릿만 남깁니다.
 * PG 호출 구간은 샘플링되지 않은 부모를 현재 컨텍스트로 둡니다. OTel 에이전트가 실제 주소를 `url.full` 로 싣는데 가릴 설정이 없어서입니다.
 * 부모 기준 샘플러(`parentbased_always_on`)를 바꾸면 빌링키가 추적에 실립니다(`OtelTraceSamplerTest`).
 */
class BillingPgHttpLog(private val metrics: OutboundCallMetrics) : ClientHttpRequestInterceptor {
    private val log = LoggerFactory.getLogger(javaClass)

    override fun intercept(
        request: HttpRequest,
        body: ByteArray,
        execution: ClientHttpRequestExecution,
    ): ClientHttpResponse {
        val target = (request.uri.host ?: "") + (request.attributes[PATH_TEMPLATE] as? String ?: "")
        val startedAt = System.nanoTime()
        log.info("결제 PG 호출 시작: method={}, target={}", request.method, target)
        val response = try {
            withoutTraceSpans { execution.execute(request, body) }
        } catch (exception: Exception) {
            metrics.record(request.uri, exception)
            log.warn(
                "결제 PG 호출 실패: method={}, target={}, elapsedMs={}, exception={}",
                request.method,
                target,
                elapsedMs(startedAt),
                exception.javaClass.simpleName,
            )
            throw exception
        }
        val status = try {
            response.statusCode.value()
        } catch (exception: Exception) {
            response.close()
            metrics.record(request.uri, exception)
            log.warn(
                "결제 PG 호출 실패: method={}, target={}, elapsedMs={}, exception={}",
                request.method,
                target,
                elapsedMs(startedAt),
                exception.javaClass.simpleName,
            )
            throw exception
        }
        metrics.record(request.uri, response)
        val line = "결제 PG 응답 수신: method={}, target={}, statusCode={}, elapsedMs={}"
        if (status >= HttpStatus.INTERNAL_SERVER_ERROR.value()) {
            log.warn(line, request.method, target, status, elapsedMs(startedAt))
        } else {
            log.info(line, request.method, target, status, elapsedMs(startedAt))
        }
        return response
    }

    private fun <T> withoutTraceSpans(call: () -> T): T =
        Context.current().with(Span.wrap(UNSAMPLED_PARENT)).makeCurrent().use { call() }

    private fun elapsedMs(startedAt: Long): Long = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startedAt)

    companion object {
        const val PATH_TEMPLATE = "heymoa.billing.pathTemplate"

        private val UNSAMPLED_PARENT = SpanContext.create(
            "00000000000000000000000000000001",
            "0000000000000001",
            TraceFlags.getDefault(),
            TraceState.getDefault(),
        )

        fun RestClient.Builder.withBillingPgHttpLog(metrics: OutboundCallMetrics): RestClient.Builder =
            requestInterceptors { list ->
                list.removeIf { it is OutboundHttpLoggingInterceptor }
                list.add(BillingPgHttpLog(metrics))
            }
    }
}
