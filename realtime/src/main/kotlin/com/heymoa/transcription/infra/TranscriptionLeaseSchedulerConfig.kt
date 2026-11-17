package com.heymoa.transcription.infra

import com.heymoa.shared.infra.ScheduledTaskErrorHandler
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler

@Configuration
class TranscriptionLeaseSchedulerConfig {
    @Bean(LEASE_SCHEDULER)
    fun transcriptionLeaseScheduler(): ThreadPoolTaskScheduler = ThreadPoolTaskScheduler().apply {
        poolSize = 1
        setThreadNamePrefix("transcription-lease-")
        setErrorHandler(ScheduledTaskErrorHandler())
    }

    companion object {
        /** `TranscriptionLeaseScheduler` 의 기본 빈 이름과 겹치면 정의가 덮여 기동이 깨집니다. */
        const val LEASE_SCHEDULER = "transcriptionLeaseTaskScheduler"
    }
}
