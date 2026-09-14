package com.heymoa.outbox.infra

import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler

@Configuration
class OutboxSchedulerConfig {
    /**
     * 공용 `taskScheduler` 는 `poolSize = 2` 에 `@Scheduled` 일곱이 물려 있고, 그중 조립은 몇 분을
     * 문다. 거기에 발행까지 얹으면 발행이 조립 뒤에 줄을 선다.
     */
    @Bean(OUTBOX_SCHEDULER)
    fun outboxScheduler(): ThreadPoolTaskScheduler = ThreadPoolTaskScheduler().apply {
        poolSize = 1
        setThreadNamePrefix("outbox-publish-")
    }

    companion object {
        const val OUTBOX_SCHEDULER = "outboxScheduler"
    }
}
