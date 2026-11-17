package com.heymoa.support.mockserver

import org.springframework.boot.test.util.TestPropertyValues
import org.springframework.context.ApplicationContextInitializer
import org.springframework.context.ConfigurableApplicationContext

/** `@DynamicPropertySource` 대신 initializer 를 씁니다. initializer 는 모든 통합 테스트가 같은 캐시 키를 갖게 하지만 `@DynamicPropertySource` 는 클래스마다 키를 가릅니다. */
class MockServerInitializer : ApplicationContextInitializer<ConfigurableApplicationContext> {
    override fun initialize(context: ConfigurableApplicationContext) {
        val tokenUri = MockServers.oauth.url("/oauth/token").toString()
        TestPropertyValues.of(
            "analysis.ai.base-url=${MockServers.ai.url("/")}",
            "integration.providers.linear.token-uri=$tokenUri",
            "integration.providers.github.token-uri=$tokenUri",
            "diarization.pyannote.base-url=${MockServers.pyannote.url("/")}",
        ).applyTo(context)
    }
}
