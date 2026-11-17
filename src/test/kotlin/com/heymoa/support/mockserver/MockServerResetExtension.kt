package com.heymoa.support.mockserver

import com.heymoa.billing.application.ChargeSendPause
import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.QueueDispatcher
import org.junit.jupiter.api.extension.BeforeEachCallback
import org.junit.jupiter.api.extension.ExtensionContext
import org.springframework.test.context.junit.jupiter.SpringExtension
import java.util.concurrent.TimeUnit

class MockServerResetExtension : BeforeEachCallback {
    override fun beforeEach(context: ExtensionContext) {
        MockServers.ai.reset()
        MockServers.oauth.reset()
        MockServers.pyannote.reset()
        resetCircuitBreakers(context)
        resetChargeSendPause(context)
    }

    private fun resetChargeSendPause(context: ExtensionContext) {
        runCatching { SpringExtension.getApplicationContext(context).getBean(ChargeSendPause::class.java) }
            .getOrNull()?.recordSettled()
    }

    private fun resetCircuitBreakers(context: ExtensionContext) {
        val registry = runCatching {
            SpringExtension.getApplicationContext(context).getBean(CircuitBreakerRegistry::class.java)
        }.getOrNull() ?: return
        registry.allCircuitBreakers.forEach { it.reset() }
    }

    private fun MockWebServer.reset() {
        // QueueDispatcher 를 갈아끼우는 것이 큐를 비우는 유일한 공개 API 입니다. 기본 QueueDispatcher 는 응답이 들어올 때까지
        // 막아 뒤에 enqueue 한 응답을 앞 요청이 가져가므로 큐가 비면 503 으로 끊습니다.
        dispatcher = QueueDispatcher().apply { setFailFast(MockResponse().setResponseCode(503)) }
        while (takeRequest(1, TimeUnit.MILLISECONDS) != null) {
        }
    }
}
