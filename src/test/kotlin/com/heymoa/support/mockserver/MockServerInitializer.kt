package com.heymoa.support.mockserver

import org.springframework.boot.test.util.TestPropertyValues
import org.springframework.context.ApplicationContextInitializer
import org.springframework.context.ConfigurableApplicationContext

/**
 * [MockServers]의 주소를 애플리케이션 프로퍼티로 꽂는다.
 *
 * `@DynamicPropertySource` 대신 initializer를 쓰는 이유가 이 클래스의 전부다 — initializer는
 * `@ContextConfiguration`에 선언되어 **모든 통합 테스트가 같은 캐시 키를 갖게** 하지만,
 * `@DynamicPropertySource`는 선언한 클래스마다 키를 갈라 컨텍스트를 새로 띄운다.
 */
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
