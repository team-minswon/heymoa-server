package com.heymoa.billing.infra

import com.heymoa.shared.infra.BILLING_EXECUTE_SCHEDULER
import com.heymoa.shared.infra.BILLING_RECOVER_SCHEDULER
import com.heymoa.shared.infra.BILLING_RENEW_SCHEDULER
import com.heymoa.shared.infra.BILLING_WATCH_SCHEDULER
import com.heymoa.shared.infra.ScheduledTaskErrorHandler
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler

/**
 * 결제 tick 전용 풀. 공용 `taskScheduler` 의 몇 분짜리 작업 뒤에 줄 서면 발급·승인과 결과 불명 복구가 그만큼 늦는다.
 * 한 풀을 둘이 나눠 쓰지 않는다(`PackageLayoutTest`) — 실행 tick 이 PG 응답을 기다리는 동안 복구가 밀리지 않게, 복구가 밀려도 감시가 돌게 나눈다.
 * 만료 sweep 은 복구 tick 끝에서 돈다.
 */
@Configuration
class BillingSchedulerConfig {
    @Bean(BILLING_EXECUTE_SCHEDULER)
    fun billingExecuteScheduler(): ThreadPoolTaskScheduler = scheduler("billing-execute-")

    @Bean(BILLING_RECOVER_SCHEDULER)
    fun billingRecoverScheduler(): ThreadPoolTaskScheduler = scheduler("billing-recover-")

    /** 갱신 tick(APP-1559). PG 를 부르지 않고 갱신 cycle·승인 시도만 만든다. */
    @Bean(BILLING_RENEW_SCHEDULER)
    fun billingRenewScheduler(): ThreadPoolTaskScheduler = scheduler("billing-renew-")

    /** 결제 이상 감시. 복구 tick 이 PG·DB 를 기다리는 동안에도 수동 확인이 제때 서도록 따로 돈다. */
    @Bean(BILLING_WATCH_SCHEDULER)
    fun billingWatchScheduler(): ThreadPoolTaskScheduler = scheduler("billing-watch-")

    private fun scheduler(prefix: String) = ThreadPoolTaskScheduler().apply {
        poolSize = 1
        setThreadNamePrefix(prefix)
        setErrorHandler(ScheduledTaskErrorHandler())
    }
}
