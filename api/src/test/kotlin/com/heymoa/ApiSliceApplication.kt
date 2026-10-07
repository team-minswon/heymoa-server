package com.heymoa

import org.springframework.boot.autoconfigure.SpringBootApplication
import org.springframework.boot.context.properties.ConfigurationPropertiesScan
import org.springframework.context.annotation.Bean
import java.time.Clock

/**
 * api 모듈 테스트의 Boot 설정. `Application` 은 조립 모듈에 있어 api 에서 보이지 않으므로 `@WebMvcTest` 가 찾을
 * `@SpringBootConfiguration` 을 여기 둔다. **패키지가 `com.heymoa` 여야** 컴포넌트 스캔이 컨트롤러를 모두 덮는다.
 *
 * 슬라이스 컨텍스트는 [com.heymoa.support.docs.AbstractWebTest] 한 벌이다 — 이 클래스에 애너테이션을 더하면 캐시 키가 갈린다.
 */
@SpringBootApplication
@ConfigurationPropertiesScan
class ApiSliceApplication {
    // 조립 모듈의 `ClockConfig` 와 같다. 그 클래스는 api 에서 안 보여 이름으로 import 하지 않고 같은 빈을 여기서 올린다
    @Bean
    fun clock(): Clock = Clock.systemUTC()
}
