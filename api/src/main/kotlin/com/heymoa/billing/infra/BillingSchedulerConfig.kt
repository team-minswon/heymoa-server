package com.heymoa.billing.infra

import com.heymoa.shared.infra.BILLING_CHARGE_RECOVER_SCHEDULER
import com.heymoa.shared.infra.BILLING_EXECUTE_SCHEDULER
import com.heymoa.shared.infra.BILLING_RECOVER_SCHEDULER
import com.heymoa.shared.infra.BILLING_RENEW_SCHEDULER
import com.heymoa.shared.infra.BILLING_WATCH_SCHEDULER
import com.heymoa.shared.infra.ScheduledTaskErrorHandler
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler

@Configuration
class BillingSchedulerConfig {
    @Bean(BILLING_EXECUTE_SCHEDULER)
    fun billingExecuteScheduler(): ThreadPoolTaskScheduler = scheduler("billing-execute-")

    @Bean(BILLING_RECOVER_SCHEDULER)
    fun billingRecoverScheduler(): ThreadPoolTaskScheduler = scheduler("billing-recover-")

    @Bean(BILLING_CHARGE_RECOVER_SCHEDULER)
    fun billingChargeRecoverScheduler(): ThreadPoolTaskScheduler = scheduler("billing-charge-recover-")

    @Bean(BILLING_RENEW_SCHEDULER)
    fun billingRenewScheduler(): ThreadPoolTaskScheduler = scheduler("billing-renew-")

    @Bean(BILLING_WATCH_SCHEDULER)
    fun billingWatchScheduler(): ThreadPoolTaskScheduler = scheduler("billing-watch-")

    private fun scheduler(prefix: String) = ThreadPoolTaskScheduler().apply {
        poolSize = 1
        setThreadNamePrefix(prefix)
        setErrorHandler(ScheduledTaskErrorHandler())
    }
}
