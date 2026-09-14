package com.heymoa.support.mockserver

import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.QueueDispatcher
import org.junit.jupiter.api.extension.BeforeEachCallback
import org.junit.jupiter.api.extension.ExtensionContext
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
