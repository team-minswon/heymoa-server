package com.heymoa.common.infra.clock

import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import java.time.Clock
import java.time.Duration

@Configuration
class ClockConfig {
    @Bean
    fun clock(): Clock = Clock.tick(Clock.systemUTC(), POSTGRES_TIMESTAMP_PRECISION)

    private companion object {
        val POSTGRES_TIMESTAMP_PRECISION: Duration = Duration.ofNanos(1_000)
    }
}
