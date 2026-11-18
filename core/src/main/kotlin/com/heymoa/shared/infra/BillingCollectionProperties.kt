package com.heymoa.shared.infra

import org.springframework.boot.context.properties.ConfigurationProperties
import java.time.Duration

const val BILLING_COLLECT_SCHEDULER = "billingCollectScheduler"

const val BILLING_RECONCILE_SCHEDULER = "billingReconcileScheduler"

@ConfigurationProperties("billing.collection")
data class BillingCollectionProperties(
    val days: Int = 14,
    val lease: Duration = Duration.ofMinutes(2),
    val classifyBatchSize: Int = 100,
    val applyBatchSize: Int = 20,
    val applyLookupLimit: Long = 5,
    val applyRetryAfter: Duration = Duration.ofMinutes(5),
    val listLagGrace: Duration = Duration.ofHours(6),
) {
    init {
        require(days > 0 && classifyBatchSize > 0 && applyBatchSize > 0 && applyLookupLimit > 0) {
            "billing.collection 의 개수 설정은 양수여야 합니다"
        }
        require(
            !lease.isNegative && !lease.isZero && !applyRetryAfter.isNegative && !listLagGrace.isNegative,
        )
    }
}
