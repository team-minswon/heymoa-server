package com.heymoa.support.mockserver

import okhttp3.mockwebserver.MockWebServer

/**
 * 통합 테스트가 공유하는 외부 HTTP mock 서버.
 *
 * 클래스마다 [MockWebServer]를 세우고 `@DynamicPropertySource`로 URL을 꽂으면 **그 프로퍼티가
 * Spring 컨텍스트 캐시 키에 들어가 클래스마다 컨텍스트가 새로 뜬다**(APP-357). 실제로 그렇게
 * 8벌이 생겨 있었다. 여기 한 벌만 두고 [MockServerInitializer]로 주입하면 모든 통합 테스트가
 * 컨텍스트 하나를 공유한다.
 *
 * 서버가 공유되므로 **앞 테스트가 남긴 응답을 뒤 테스트가 받을 수 있다.**
 * [MockServerResetExtension]이 매 테스트 전에 비운다 — `PostgresDataCleaner`와 같은 규율이다.
 *
 * 종료 훅을 두지 않는다. 테스트 JVM이 끝나면 같이 사라지고, 중간에 닫으면 뒤 테스트가 쓸 서버가
 * 없어진다(클래스마다 `@AfterAll shutdown()`을 두던 예전 구조가 그래서 성립했던 것이다).
 */
object MockServers {
    /** heymoa-ai. `analysis.ai.base-url`이 가리킨다. */
    val ai: MockWebServer = MockWebServer().apply { start() }

    /** 도구 연동 OAuth 토큰 엔드포인트. linear·github이 같은 서버를 본다. */
    val oauth: MockWebServer = MockWebServer().apply { start() }

    /** pyannote 화자 분리. `diarization.pyannote.base-url`이 가리킨다 (APP-419). */
    val pyannote: MockWebServer = MockWebServer().apply { start() }
}
