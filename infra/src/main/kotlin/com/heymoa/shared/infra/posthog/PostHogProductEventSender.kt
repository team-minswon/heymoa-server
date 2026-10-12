package com.heymoa.shared.infra.posthog

import com.heymoa.shared.application.ProductEvent
import com.heymoa.shared.application.ProductEventPort
import com.heymoa.shared.infra.PRODUCT_EVENT_EXECUTOR
import org.slf4j.LoggerFactory
import org.springframework.beans.factory.annotation.Qualifier
import org.springframework.http.MediaType
import org.springframework.stereotype.Component
import org.springframework.web.client.RestClient
import org.springframework.web.client.RestClientException
import java.util.concurrent.Executor

/**
 * 제품 사건을 PostHog 수집 엔드포인트에 하나씩 보낸다 (APP-1071). SDK 를 들이지 않았다 — 사건 하나에 HTTP 한 번이고,
 * 주입받은 `RestClient.Builder` 에 바깥 호출 로그·지표·시간 제한이 이미 걸려 있다.
 *
 * **본 요청을 절대 실패시키지 않는다.** 전용 실행기에서 보내고, 실패는 WARN 한 줄로 끝낸다.
 *
 * - API 키는 본문에 싣는다. 바깥 호출 로그는 host·path 만 남기므로 쿼리에 실으면 안 된다.
 * - `$geoip_disable` — 서버 IP(서울 리전)로 위치를 추정하면 web 이 남긴 사람의 위치를 덮는다.
 */
@Component
class PostHogProductEventSender(
    restClientBuilder: RestClient.Builder,
    private val properties: PostHogProperties,
    @Qualifier(PRODUCT_EVENT_EXECUTOR) private val executor: Executor,
) : ProductEventPort {
    private val log = LoggerFactory.getLogger(javaClass)
    private val restClient = restClientBuilder.baseUrl(properties.host).build()

    override fun capture(event: ProductEvent) {
        if (!properties.enabled) return
        executor.execute { send(event) }
    }

    private fun send(event: ProductEvent) {
        try {
            restClient.post()
                .uri(CAPTURE_PATH)
                .contentType(MediaType.APPLICATION_JSON)
                .body(body(event))
                .retrieve()
                .toBodilessEntity()
        } catch (e: RestClientException) {
            log.warn("제품 사건 전송 실패: event={}, exception={}", event.name.wire, e.javaClass.simpleName)
        }
    }

    private fun body(event: ProductEvent): Map<String, Any> = mapOf(
        "api_key" to properties.apiKey,
        "event" to event.name.wire,
        "distinct_id" to event.userId,
        "properties" to event.properties +
            listOfNotNull(event.workspaceId?.let { "workspace_id" to it }) +
            mapOf("\$lib" to LIB, "\$geoip_disable" to true),
    )

    private companion object {
        const val CAPTURE_PATH = "/i/v0/e/"
        const val LIB = "heymoa-server"
    }
}
