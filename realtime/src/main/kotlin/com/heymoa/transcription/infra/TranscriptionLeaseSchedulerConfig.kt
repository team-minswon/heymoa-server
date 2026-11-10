package com.heymoa.transcription.infra

import com.heymoa.shared.infra.ScheduledTaskErrorHandler
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler

/**
 * 전사 리스 갱신만 도는 전용 스케줄러 풀.
 *
 * 늦으면 살아 있는 녹음이 남에게 뺏긴 것처럼 보이는 유일한 주기 작업이라 뺀다. 공용 `taskScheduler` 에는
 * 화자 분리 조립(몇 분)과 결과 재조회가 물려 있어, 둘이 길어지면 받을 스레드가 없다. 리스가 15초를 넘게 못
 * 밀리면 다른 기기의 부착을 막지 못하고, 재개 창이 지나면 워치독이 멀쩡한 녹음을 닫는다.
 */
@Configuration
class TranscriptionLeaseSchedulerConfig {
    @Bean(LEASE_SCHEDULER)
    fun transcriptionLeaseScheduler(): ThreadPoolTaskScheduler = ThreadPoolTaskScheduler().apply {
        poolSize = 1
        setThreadNamePrefix("transcription-lease-")
        setErrorHandler(ScheduledTaskErrorHandler())
    }

    companion object {
        /** `TranscriptionLeaseScheduler` 의 기본 빈 이름과 겹치면 정의가 덮여 기동이 깨진다. */
        const val LEASE_SCHEDULER = "transcriptionLeaseTaskScheduler"
    }
}
