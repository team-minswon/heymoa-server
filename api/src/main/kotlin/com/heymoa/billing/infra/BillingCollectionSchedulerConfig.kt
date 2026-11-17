package com.heymoa.billing.infra

import com.heymoa.shared.infra.BILLING_COLLECT_SCHEDULER
import com.heymoa.shared.infra.BILLING_RECONCILE_SCHEDULER
import com.heymoa.shared.infra.ScheduledTaskErrorHandler
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler

@Configuration
class BillingCollectionSchedulerConfig {
    @Bean(BILLING_COLLECT_SCHEDULER)
    fun billingCollectScheduler(): ThreadPoolTaskScheduler = ThreadPoolTaskScheduler().apply {
        poolSize = 1
        setThreadNamePrefix("billing-collect-")
        setErrorHandler(ScheduledTaskErrorHandler())
    }

    @Bean(BILLING_RECONCILE_SCHEDULER)
    fun billingReconcileScheduler(): ThreadPoolTaskScheduler = ThreadPoolTaskScheduler().apply {
        poolSize = 1
        setThreadNamePrefix("billing-reconcile-")
        setErrorHandler(ScheduledTaskErrorHandler())
    }
}
