package com.heymoa.outbox.infra

import com.heymoa.shared.infra.ScheduledTaskErrorHandler
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler

@Configuration
class OutboxSchedulerConfig {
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
