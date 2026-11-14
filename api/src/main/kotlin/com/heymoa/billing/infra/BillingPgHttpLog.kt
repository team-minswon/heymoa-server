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
 * PG 호출의 외부 호출 경계 로그. 승인 경로가 `/v1/billing/{billingKey}` 라 공용 [OutboundHttpLoggingInterceptor] 는
 * 실제 경로(빌링키)를 로그에 남깁니다. 그래서 PG 클라이언트는 공용 인터셉터를 빼고 이것을 겁니다 — 경로는 **템플릿**만, 그 밖에는
 * 상태 코드·소요 ms·예외 이름만 남깁니다. 호출 지표(`outbound.calls`, 호스트 태그)는 공용 인터셉터와 같게 셉니다.
 *
 * 템플릿은 요청 속성 [PATH_TEMPLATE] 으로 받습니다(`RestClient` 의 `.attribute(PATH_TEMPLATE, path)`). 없으면 호스트만 남깁니다.
 *
 * **PG 호출 구간은 추적 스팬을 만들지 않습니다.** 나이스페이 승인·빌키 삭제는 경로(`/v1/subscribe/{bid}/…`)에 빌링키가 있고,
 * OTel 자바 에이전트의 HTTP 클라이언트 계측은 실제 주소를 `url.full` 로 싣는데 경로를 가리는 설정이 없습니다. 그래서
 * `execution.execute` 구간만 샘플링되지 않은 부모([UNSAMPLED_PARENT])를 현재 컨텍스트로 두어, 부모 기준 샘플러
 * (에이전트 기본 `parentbased_always_on`)가 그 안의 스팬을 버리게 합니다. 샘플러를 부모 기준이 아닌 것으로 바꾸면 빌링키가
 * 추적에 실립니다(`OtelTraceSamplerTest` 가 배포 설정을 지킵니다). 호출 시간·상태는 이 경계 로그와 `outbound.calls` 가 남깁니다.
 * 에이전트가 없는 환경에서는 아무 일도 하지 않습니다.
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
        // 공용 인터셉터와 같은 이유로 상태 줄을 지금 읽다 실패하면 응답을 닫습니다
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

        /** 아무것도 기록되지 않는 구간의 부모라 ID 는 의미가 없고, 유효하기만 하면 됩니다(무효하면 계측이 새 루트를 만들어 샘플링합니다). */
        private val UNSAMPLED_PARENT = SpanContext.create(
            "00000000000000000000000000000001",
            "0000000000000001",
            TraceFlags.getDefault(),
            TraceState.getDefault(),
        )

        /** 공용 경계 로그를 빼고 이 경계 로그를 겁니다. PG 클라이언트를 만드는 빌더에 씁니다. */
        fun RestClient.Builder.withBillingPgHttpLog(metrics: OutboundCallMetrics): RestClient.Builder =
            requestInterceptors { list ->
                list.removeIf { it is OutboundHttpLoggingInterceptor }
                list.add(BillingPgHttpLog(metrics))
            }
    }
}
