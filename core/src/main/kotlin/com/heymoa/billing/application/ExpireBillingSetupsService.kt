package com.heymoa.billing.application

import com.heymoa.shared.infra.BillingProperties
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import org.springframework.transaction.support.TransactionSynchronizationManager
import org.springframework.transaction.support.TransactionTemplate
import java.time.Clock
import java.time.Instant

/**
 * 만료된 시작 전(CREATED·AUTHORIZED) 등록을 닫아 진행 슬롯을 비운다. ISSUING 이후는 건드리지 않는다. 행마다 짧은 TX 에서 잠그고
 * 상태를 다시 본다 — 후보를 고른 뒤 complete 가 먼저 시작했을 수 있다. 닫은 건수를 돌려준다.
 */
@Service
class ExpireBillingSetupsService(
    private val setups: SetupRepository,
    private val properties: BillingProperties,
    private val transactionTemplate: TransactionTemplate,
    private val clock: Clock,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    operator fun invoke(now: Instant = clock.instant()): Int {
        // 행마다 짧은 TX 로 닫는다. 상위 TX 가 있으면 전부 한 TX 가 되어 complete 와 길게 엉킨다
        check(!TransactionSynchronizationManager.isActualTransactionActive()) { "결제 등록 만료 sweep 은 트랜잭션 밖에서 불러야 합니다" }
        val expired = setups.findExpiredBeforeStartIds(now, properties.claimBatchSize).count { id ->
            transactionTemplate.execute {
                val setup = setups.findByIdForUpdate(id)
                if (setup == null || !setup.status.closableBeforeStart || setup.expiresAt > now) return@execute false
                setups.save(setup.apply { expire() })
                true
            } == true
        }
        if (expired > 0) log.info("결제 카드 등록 만료 완료: count={}", expired)
        return expired
    }
}
