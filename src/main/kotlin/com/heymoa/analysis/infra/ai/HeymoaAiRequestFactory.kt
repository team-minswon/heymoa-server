package com.heymoa.analysis.infra.ai

import org.springframework.boot.http.client.ClientHttpRequestFactoryBuilder
import org.springframework.boot.http.client.ClientHttpRequestFactorySettings
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.http.client.ClientHttpRequestFactory
import java.net.http.HttpClient

/**
 * heymoa-ai를 부르는 클라이언트가 공유하는 request factory.
 *
 * **HTTP/1.1로 고정하는 것이 이 클래스의 존재 이유다 (APP-217).** Boot가 auto-config하는
 * `JdkClientHttpRequestFactory`는 JDK [HttpClient]의 기본값을 쓰는데, 그 기본값이 HTTP/2다.
 * 평문 대상에는 h2c 업그레이드를 시도하면서 **첫 요청을 본문 없이** 보낸다 — 본문은 업그레이드가
 * 성사된 뒤 h2 스트림에 실을 참이기 때문이다.
 *
 * heymoa-ai는 uvicorn(h11)이라 HTTP/2를 지원하지 않는다. 업그레이드를 무시하고 그 본문 없는
 * 요청을 그대로 처리하므로 FastAPI가 `body: Field required`로 400을 낸다. 실제로 프로덕션에서
 * 분석 디스패치가 10시간 동안 100% 실패했다.
 *
 * 전역 `spring.http.client` 설정을 내리지 않는 이유는 HTTPS 상대(Linear·GitHub OAuth)는 ALPN으로
 * 정상 협상해서 HTTP/2가 잘 돌기 때문이다. 문제 범위는 **평문 heymoa-ai 호출**뿐이다.
 *
 * **타임아웃은 [ClientHttpRequestFactorySettings]에서 받는다.** `RestClient.Builder`에
 * `requestFactory()`로 다른 factory를 끼우면 auto-config된 factory가 통째로 교체되므로
 * `spring.http.client.connect-timeout`·`read-timeout`(3s·10s)이 **같이 사라진다.** 그 설정 빈을
 * 그대로 넘겨 값을 한 곳에서만 관리한다.
 */
@Configuration
class HeymoaAiRequestFactory {
    @Bean
    fun heymoaAiRequestFactory(settings: ClientHttpRequestFactorySettings): ClientHttpRequestFactory =
        ClientHttpRequestFactoryBuilder.jdk()
            .withHttpClientCustomizer { it.version(HttpClient.Version.HTTP_1_1) }
            .build(settings)
}
