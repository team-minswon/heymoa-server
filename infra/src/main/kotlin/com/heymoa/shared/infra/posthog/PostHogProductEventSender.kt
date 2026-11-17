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

/** API 키는 본문에 싣습니다(경계 로그가 host·path 만 남깁니다). `$geoip_disable` 은 서버 IP 로 추정한 위치가 web 이 남긴 위치를 덮지 않게 합니다. */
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
