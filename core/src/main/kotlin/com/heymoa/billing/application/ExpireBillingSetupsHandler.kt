package com.heymoa.billing.application

import com.heymoa.billing.domain.Setup
import com.heymoa.billing.domain.SetupStatus
import com.heymoa.shared.infra.BillingProperties
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Component
import org.springframework.transaction.support.TransactionTemplate
import java.time.Instant

/**
 * 진행 슬롯을 비운다. 복구 tick 끝에서 부른다(전용 스케줄이 없다). 만료된 시작 전(CREATED) 등록은 EXPIRED, 선점한 카드 제출이 결과를
 * 반영하지 못하고 리스가 지난 ISSUING 은 ISSUE_UNKNOWN 이다(발급됐는지 모르고 다시 보낼 카드 정보가 없다). 행마다 짧은 TX 에서 잠그고 상태를
 * 다시 본다 — 후보를 고른 뒤 카드 제출이 먼저 시작했거나 결과를 반영했을 수 있다. 닫은 건수를 돌려준다. 트랜잭션 밖에서 부른다.
 */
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
