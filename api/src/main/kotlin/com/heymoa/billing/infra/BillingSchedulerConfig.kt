package com.heymoa.billing.infra

import com.heymoa.shared.infra.BILLING_EXECUTE_SCHEDULER
import com.heymoa.shared.infra.BILLING_RECOVER_SCHEDULER
import com.heymoa.shared.infra.BILLING_RENEW_SCHEDULER
import com.heymoa.shared.infra.BILLING_SWEEP_SCHEDULER
import com.heymoa.shared.infra.ScheduledTaskErrorHandler
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler

/**
 * 결제 tick 전용 풀. 공용 `taskScheduler` 의 몇 분짜리 작업 뒤에 줄 서면 발급·승인과 결과 불명 복구가 그만큼 늦는다.
 * 한 풀을 둘이 나눠 쓰지 않는다(`PackageLayoutTest`) — 실행 tick 이 PG 응답을 기다리는 동안 복구·만료가 밀리지 않게 셋으로 둔다.
 */
@Configuration
class BillingSchedulerConfig {
    @Bean(BILLING_EXECUTE_SCHEDULER)
    fun billingExecuteScheduler(): ThreadPoolTaskScheduler = scheduler("billing-execute-")

    @Bean(BILLING_RECOVER_SCHEDULER)
    fun billingRecoverScheduler(): ThreadPoolTaskScheduler = scheduler("billing-recover-")

    @Bean(BILLING_SWEEP_SCHEDULER)
    fun billingSweepScheduler(): ThreadPoolTaskScheduler = scheduler("billing-sweep-")

    /** 갱신 tick(APP-1559). PG 를 부르지 않고 갱신 cycle·승인 시도만 만든다. */
    @Bean(BILLING_RENEW_SCHEDULER)
    fun billingRenewScheduler(): ThreadPoolTaskScheduler = scheduler("billing-renew-")

    private fun scheduler(prefix: String) = ThreadPoolTaskScheduler().apply {
        poolSize = 1
        setThreadNamePrefix(prefix)
        setErrorHandler(ScheduledTaskErrorHandler())
    }
}
