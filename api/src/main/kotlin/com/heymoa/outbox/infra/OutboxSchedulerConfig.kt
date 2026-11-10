package com.heymoa.outbox.infra

import com.heymoa.shared.infra.ScheduledTaskErrorHandler
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler

@Configuration
class OutboxSchedulerConfig {
    /**
     * 공용 `taskScheduler` 에는 몇 분씩 무는 작업이 물려 있다. 거기에 발행까지 얹으면
     * 발행이 그 뒤에 줄을 선다.
     */
    @Bean(OUTBOX_SCHEDULER)
    fun outboxScheduler(): ThreadPoolTaskScheduler = ThreadPoolTaskScheduler().apply {
        poolSize = 1
        setThreadNamePrefix("outbox-publish-")
        setErrorHandler(ScheduledTaskErrorHandler())
    }

    companion object {
        const val OUTBOX_SCHEDULER = "outboxScheduler"
    }
}
