package com.heymoa.support.mockserver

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
        dispatcher = QueueDispatcher()
        // 기록된 요청은 dispatcher와 별개 큐라 따로 비운다. null이 나올 때까지가 곧 비어 있다는 뜻이다.
        while (takeRequest(1, TimeUnit.MILLISECONDS) != null) {
            // 버리기만 한다
        }
    }
}
