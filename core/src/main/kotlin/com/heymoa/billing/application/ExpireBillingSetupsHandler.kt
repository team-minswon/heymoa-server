package com.heymoa.billing.application

import com.heymoa.shared.infra.BillingProperties
import org.springframework.stereotype.Component
import org.springframework.transaction.support.TransactionTemplate
import java.time.Instant

/**
 * 만료된 시작 전(CREATED·AUTHORIZED) 등록을 닫아 진행 슬롯을 비운다. 복구 tick 끝에서 부른다(전용 스케줄이 없다). ISSUING 이후는
 * 건드리지 않는다. 행마다 짧은 TX 에서 잠그고 상태를 다시 본다 — 후보를 고른 뒤 complete 가 먼저 시작했을 수 있다. 닫은 건수를 돌려준다.
 * 행마다 짧은 TX 로 닫으므로 트랜잭션 밖에서 부른다(복구 tick 이 이미 확인한다).
 */
@Component
class ExpireBillingSetupsHandler(
    private val setups: SetupRepository,
    private val properties: BillingProperties,
    private val transactionTemplate: TransactionTemplate,
) {
    fun expire(now: Instant): Int = setups.findExpiredBeforeStartIds(now, properties.claimBatchSize).count { id ->
        transactionTemplate.execute {
            val setup = setups.findByIdForUpdate(id)
            if (setup == null || !setup.status.closableBeforeStart || setup.expiresAt > now) return@execute false
            setups.save(setup.apply { expire() })
            true
        } == true
    }
}
