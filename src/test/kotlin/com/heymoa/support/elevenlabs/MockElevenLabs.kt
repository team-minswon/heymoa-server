package com.heymoa.support.elevenlabs

import org.junit.jupiter.api.extension.BeforeEachCallback
import org.junit.jupiter.api.extension.ExtensionContext
import org.springframework.boot.test.util.TestPropertyValues
import org.springframework.context.ApplicationContextInitializer
import org.springframework.context.ConfigurableApplicationContext

/**
 * Spring 컨텍스트를 띄우는 테스트가 공유하는 ElevenLabs realtime mock.
 *
 * 예전에는 `TranscriptionStompControllerApiTest`가 companion object에 자기 인스턴스를 두고
 * `@DynamicPropertySource`로 주소를 꽂았다. 그 애노테이션이 **컨텍스트 캐시 키의 일부**라 이
 * 클래스만 자기 컨텍스트를 따로 띄웠고, 그래서 전사 흐름 테스트를 인수 테스트로 옮길 수 없었다
 * (옮기면 컨텍스트가 하나 더 늘어난다).
 *
 * 여기 한 벌만 두고 [MockElevenLabsInitializer]로 주입하면 모든 `ApiTest`·`AcceptanceTest`가
 * 컨텍스트 하나를 공유한다.
 *
 * **기본 설정만 공유한다.** `acknowledgeSessionStarted = false` 같은 변형은
 * `ElevenLabsRealtimeTranscriptionClientTest`가 `use { }`로 자기 인스턴스를 만들어 쓴다 —
 * 그쪽은 Spring을 타지 않으므로 여기 영향이 없다.
 */
object MockElevenLabs {
    val server: MockElevenLabsRealtimeServer = MockElevenLabsRealtimeServer().apply { start() }
}

/** [MockElevenLabs]의 주소를 애플리케이션 프로퍼티로 꽂는다. */
class MockElevenLabsInitializer : ApplicationContextInitializer<ConfigurableApplicationContext> {
    override fun initialize(context: ConfigurableApplicationContext) {
        TestPropertyValues.of(
            "transcription.elevenlabs.api-key=test-elevenlabs-key",
            "transcription.elevenlabs.endpoint=${MockElevenLabs.server.endpoint()}",
        ).applyTo(context)
    }
}

/**
 * 매 테스트 전에 mock 상태를 비운다.
 *
 * 열린 소켓·수신 메시지·대기 중 script가 남으면 다음 테스트가 **앞 테스트의 시나리오를 이어받는다.**
 * `PostgresDataCleanupExtension`·`MockServerResetExtension`과 같은 규율이다.
 */
class MockElevenLabsResetExtension : BeforeEachCallback {
    override fun beforeEach(context: ExtensionContext) {
        MockElevenLabs.server.reset()
    }
}
