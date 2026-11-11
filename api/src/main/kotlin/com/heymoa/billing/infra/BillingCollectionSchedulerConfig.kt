package com.heymoa.billing.infra

import com.heymoa.shared.infra.BILLING_COLLECT_SCHEDULER
import com.heymoa.shared.infra.ScheduledTaskErrorHandler
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler

/** 거래 수집 tick 전용 풀(크기 1). 결제 실행·복구 tick 과 나눠 쓰지 않는다(`PackageLayoutTest`). */
@Configuration
class BillingCollectionSchedulerConfig {
    @Bean(BILLING_COLLECT_SCHEDULER)
    fun billingCollectScheduler(): ThreadPoolTaskScheduler = ThreadPoolTaskScheduler().apply {
        poolSize = 1
        setThreadNamePrefix("billing-collect-")
        setErrorHandler(ScheduledTaskErrorHandler())
    }
}
