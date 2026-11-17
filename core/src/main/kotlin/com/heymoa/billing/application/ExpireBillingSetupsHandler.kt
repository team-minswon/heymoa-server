package com.heymoa.billing.application

import com.heymoa.billing.domain.Setup
import com.heymoa.billing.domain.SetupStatus
import com.heymoa.shared.infra.BillingProperties
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Component
import org.springframework.transaction.support.TransactionTemplate
import java.time.Instant

@Component
class ExpireBillingSetupsHandler(
    private val setups: SetupRepository,
    private val properties: BillingProperties,
    private val transactionTemplate: TransactionTemplate,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    fun expire(now: Instant): Int {
        val expired = setups.findExpiredBeforeStartIds(now, properties.claimBatchSize).count { id ->
            close(id) { if (it.status.closableBeforeStart && it.expiresAt <= now) it.apply { expire() } else null } !=
                null
        }
        val abandoned = setups.findAbandonedIssuingIds(now, properties.claimBatchSize).count { id ->
            val closed = close(id) { setup ->
                val lease = setup.leaseUntil
                if (setup.status == SetupStatus.ISSUING && lease != null &&
                    lease <= now
                ) {
                    setup.apply { issueUnknown() }
                } else {
                    null
                }
            }
            if (closed != null) log.warn("결제 카드 발급 결과 불명: setupId={}, reason=lease_expired", id)
            closed != null
        }
        return expired + abandoned
    }

    private fun close(id: String, transition: (Setup) -> Setup?): Setup? = transactionTemplate.execute {
        setups.findByIdForUpdate(id)?.let(transition)?.let(setups::save)
    }
}
