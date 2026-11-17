package com.heymoa

import org.springframework.boot.autoconfigure.SpringBootApplication
import org.springframework.boot.context.properties.ConfigurationPropertiesScan
import org.springframework.context.annotation.Bean
import java.time.Clock

// `@WebMvcTest` 가 찾는 Boot 설정입니다. 패키지가 `com.heymoa` 여야 컴포넌트 스캔이 컨트롤러를 모두 덮습니다.
@SpringBootApplication
@ConfigurationPropertiesScan
class ApiSliceApplication {
    @Bean
    fun clock(): Clock = Clock.systemUTC()
}
