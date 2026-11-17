package com.heymoa.support.soniox

import org.junit.jupiter.api.extension.BeforeEachCallback
import org.junit.jupiter.api.extension.ExtensionContext
import org.springframework.boot.test.util.TestPropertyValues
import org.springframework.context.ApplicationContextInitializer
import org.springframework.context.ConfigurableApplicationContext

/** 한 벌만 둡니다. 테스트마다 `@DynamicPropertySource` 로 꽂으면 그것이 컨텍스트 캐시 키라 컨텍스트가 따로 뜹니다. */
object MockSoniox {
    val server: MockSonioxRealtimeServer = MockSonioxRealtimeServer().apply { start() }
}

class MockSonioxInitializer : ApplicationContextInitializer<ConfigurableApplicationContext> {
    override fun initialize(context: ConfigurableApplicationContext) {
        TestPropertyValues.of(
            "transcription.soniox.api-key=test-soniox-key",
            "transcription.soniox.endpoint=${MockSoniox.server.endpoint()}",
        ).applyTo(context)
    }
}

class MockSonioxResetExtension : BeforeEachCallback {
    override fun beforeEach(context: ExtensionContext) {
        MockSoniox.server.reset()
    }
}
