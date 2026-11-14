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

/**
 * 공유 [MockServers]의 상태를 매 테스트 전에 비운다.
 *
 * 서버가 클래스 사이에 공유되므로, 응답을 enqueue해놓고 쓰지 않은 테스트가 있으면 **다음 테스트가
 * 그 응답을 받는다.** 기록된 요청도 마찬가지로 남아 `takeRequest()` 단언을 어긋나게 만든다.
 * 둘 다 실패가 실행 순서에 의존하게 만드는 종류라 여기서 끊는다.
 */
class MockServerResetExtension : BeforeEachCallback {
    override fun beforeEach(context: ExtensionContext) {
        MockServers.ai.reset()
        MockServers.oauth.reset()
        MockServers.pyannote.reset()
        resetCircuitBreakers(context)
        resetChargeSendPause(context)
    }

    /** 승인 전송 보류도 검사 사이에 공유되는 상태다. 앞선 검사의 결과 불명이 뒤 검사의 승인을 막지 않게 확정 결과로 푼다. */
    private fun resetChargeSendPause(context: ExtensionContext) {
        runCatching { SpringExtension.getApplicationContext(context).getBean(ChargeSendPause::class.java) }
            .getOrNull()?.recordSettled()
    }

    /**
     * **차단기도 검사 사이에 공유되는 상태다.** 세 서버가 전부 `localhost` 라 회로 이름이
     * 포트로만 갈리고, 응답을 안 넣은 검사가 받는 fail-fast 가 `503` 이라 그대로 실패로 센다.
     * 안 비우면 앞선 검사가 연 회로가 뒤 검사의 호출을 막고, 그 실패는 **실행 순서에** 의존한다 —
     * 위 큐 비우기와 정확히 같은 종류의 병이다.
     */
    private fun resetCircuitBreakers(context: ExtensionContext) {
        val registry = runCatching {
            SpringExtension.getApplicationContext(context).getBean(CircuitBreakerRegistry::class.java)
        }.getOrNull() ?: return
        registry.allCircuitBreakers.forEach { it.reset() }
    }

    private fun MockWebServer.reset() {
        // 큐에 남은 응답을 버린다. QueueDispatcher를 갈아끼우는 것이 공개 API로 가능한 유일한 방법이다.
        //
        // 큐가 비어 있으면 기다리지 않고 503으로 끊는다. 기본 QueueDispatcher는 응답이 들어올 때까지 막는데,
        // 커밋 뒤 계기가 보낸 요청이 거기 걸리면 **그 뒤에 enqueue한 응답을 그쪽이 가져간다.** 검사가 기다리던
        // 응답이 사라져 실패가 타이밍에 의존하게 되고, 막힌 요청이 검사 경계를 넘으면 그 트랜잭션이 다음 검사의
        // TRUNCATE와 deadlock까지 만든다. 응답을 미리 넣어두는 검사는 그대로 동작한다.
        dispatcher = QueueDispatcher().apply { setFailFast(MockResponse().setResponseCode(503)) }
        // 기록된 요청은 dispatcher와 별개 큐라 따로 비운다. null이 나올 때까지가 곧 비어 있다는 뜻이다.
        while (takeRequest(1, TimeUnit.MILLISECONDS) != null) {
            // 버리기만 한다
        }
    }
}
