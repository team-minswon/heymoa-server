package com.heymoa.project.infra

import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler

@Configuration
class SummaryRedispatchSchedulerConfig {
    /**
     * 요약 접수를 다시 요청할 때를 재는 스레드 하나다. 기다리는 동안 분석 dispatch executor 스레드를 잡지 않으려고 따로 둔다.
     * 때가 되면 접수를 그 executor 에 넘기기만 하므로 이 스레드는 오래 물리지 않는다.
     */
    @Bean(SUMMARY_REDISPATCH_SCHEDULER)
    fun summaryRedispatchScheduler(): ThreadPoolTaskScheduler = ThreadPoolTaskScheduler().apply {
        poolSize = 1
        setThreadNamePrefix("summary-redispatch-")
    }

    companion object {
        const val SUMMARY_REDISPATCH_SCHEDULER = "summaryRedispatchScheduler"
    }
}
