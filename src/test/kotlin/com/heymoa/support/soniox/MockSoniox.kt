package com.heymoa.support.soniox

import org.junit.jupiter.api.extension.BeforeEachCallback
import org.junit.jupiter.api.extension.ExtensionContext
import org.springframework.boot.test.util.TestPropertyValues
import org.springframework.context.ApplicationContextInitializer
import org.springframework.context.ConfigurableApplicationContext

/**
 * Spring 컨텍스트를 띄우는 테스트가 공유하는 Soniox realtime mock.
 *
 * **한 벌만 둔다.** 테스트마다 자기 인스턴스를 `@DynamicPropertySource` 로 꽂으면 그 애노테이션이
 * **컨텍스트 캐시 키의 일부**라 그 클래스만 컨텍스트를 따로 띄운다.
 */
object MockSoniox {
    val server: MockSonioxRealtimeServer = MockSonioxRealtimeServer().apply { start() }
}

/** [MockSoniox] 의 주소를 애플리케이션 프로퍼티로 꽂는다. */
class MockSonioxInitializer : ApplicationContextInitializer<ConfigurableApplicationContext> {
    override fun initialize(context: ConfigurableApplicationContext) {
        TestPropertyValues.of(
            "transcription.soniox.api-key=test-soniox-key",
            "transcription.soniox.endpoint=${MockSoniox.server.endpoint()}",
        ).applyTo(context)
    }
}

/**
 * 매 테스트 전에 mock 상태를 비운다.
 *
 * 열린 소켓·수신 메시지가 남으면 다음 테스트가 **앞 테스트의 시나리오를 이어받는다.**
 */
class MockSonioxResetExtension : BeforeEachCallback {
    override fun beforeEach(context: ExtensionContext) {
        MockSoniox.server.reset()
    }
}
