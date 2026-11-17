package com.heymoa.transcription.infra

import com.heymoa.shared.infra.ScheduledTaskErrorHandler
import com.heymoa.shared.infra.TRANSCRIPTION_LEASE_SCHEDULER
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler

@Configuration
class TranscriptionLeaseSchedulerConfig {
    @Bean(TRANSCRIPTION_LEASE_SCHEDULER)
    fun transcriptionLeaseScheduler(): ThreadPoolTaskScheduler = ThreadPoolTaskScheduler().apply {
        poolSize = 1
        setThreadNamePrefix("transcription-lease-")
        setErrorHandler(ScheduledTaskErrorHandler())
    }
}
