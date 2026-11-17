package com.heymoa.shared.infra.valkey

import io.lettuce.core.TimeoutOptions
import org.springframework.boot.context.properties.ConfigurationProperties
import org.springframework.boot.data.redis.autoconfigure.LettuceClientOptionsBuilderCustomizer
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import java.time.Duration

@ConfigurationProperties("app.valkey")
data class ValkeyTimeoutProperties(val commandTimeout: Duration = Duration.ofSeconds(2))

@Configuration
class ValkeyClientConfig {
    // Lettuce 는 spring.data.redis.timeout 을 연결 초기화(TLS·AUTH) 시한으로도 씁니다. 명령 시한은 여기서 따로 고정합니다.
    @Bean
    fun valkeyCommandTimeout(properties: ValkeyTimeoutProperties) = LettuceClientOptionsBuilderCustomizer { builder ->
        builder.timeoutOptions(TimeoutOptions.builder().fixedTimeout(properties.commandTimeout).build())
    }
}
