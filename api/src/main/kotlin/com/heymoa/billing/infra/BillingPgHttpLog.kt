package com.heymoa.billing.infra

import com.heymoa.common.infra.http.OutboundCallMetrics
import com.heymoa.common.infra.http.OutboundHttpLoggingInterceptor
import org.slf4j.LoggerFactory
import org.springframework.http.HttpRequest
import org.springframework.http.HttpStatus
import org.springframework.http.client.ClientHttpRequestExecution
import org.springframework.http.client.ClientHttpRequestInterceptor
import org.springframework.http.client.ClientHttpResponse
import org.springframework.web.client.RestClient
import java.util.concurrent.TimeUnit

/**
 * PG(fake·토스) 호출의 외부 호출 경계 로그. 승인 경로가 `/v1/billing/{billingKey}` 라 공용 [OutboundHttpLoggingInterceptor] 는
 * 실제 경로(빌링키)를 로그에 남깁니다. 그래서 PG 클라이언트는 공용 인터셉터를 빼고 이것을 겁니다 — 경로는 **템플릿**만, 그 밖에는
 * 상태 코드·소요 ms·예외 이름만 남깁니다. 호출 지표(`outbound.calls`, 호스트 태그)는 공용 인터셉터와 같게 셉니다.
 *
 * 템플릿은 요청 속성 [PATH_TEMPLATE] 으로 받습니다(`RestClient` 의 `.attribute(PATH_TEMPLATE, path)`). 없으면 호스트만 남깁니다.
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
            execution.execute(request, body)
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

    private fun elapsedMs(startedAt: Long): Long = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startedAt)

    companion object {
        const val PATH_TEMPLATE = "heymoa.billing.pathTemplate"

        /** 공용 경계 로그를 빼고 이 경계 로그를 겁니다. PG 클라이언트를 만드는 빌더에 씁니다. */
        fun RestClient.Builder.withBillingPgHttpLog(metrics: OutboundCallMetrics): RestClient.Builder =
            requestInterceptors { list ->
                list.removeIf { it is OutboundHttpLoggingInterceptor }
                list.add(BillingPgHttpLog(metrics))
            }
    }
}
