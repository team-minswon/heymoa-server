package com.heymoa.billing.application

import com.heymoa.shared.infra.BillingCollectionProperties
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import org.springframework.transaction.support.TransactionSynchronizationManager
import java.time.Clock
import java.time.Duration
import java.time.Instant

/**
 * 거래 수집 tick(APP-1561). 집을 수 있는 scan 을 페이지 단위로 읽고, 분류 전 staging 행을 분류한 뒤, 적용 대기 행을 PG 단건 조회로 확정해
 * 반영한다(수집 → 분류 → 적용). 할 일이 없으면 「할 일이 있나」 SQL 한 번으로 끝난다(scan 은 [CreateTransactionScanService] 로만 생긴다).
 *
 * **트랜잭션 밖에서만 부른다**(claim·PG 조회·저장은 각자). 처리한 scan·행 수를 돌려준다.
 */
@Service
class RunTransactionCollectionTickService(
    private val repository: TransactionCollectionRepository,
    private val collect: CollectTransactionsHandler,
    private val classify: ClassifyRemoteTransactionsHandler,
    private val apply: ApplyRemoteTransactionsHandler,
    private val properties: BillingCollectionProperties,
    private val clock: Clock,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    /** 시험이 리스를 앞당겨 보려고 [now] 만큼 옮긴 시계로 돈다. */
    operator fun invoke(now: Instant): Int = invoke(Clock.offset(clock, Duration.between(clock.instant(), now)))

    operator fun invoke(clock: Clock = this.clock): Int {
        check(!TransactionSynchronizationManager.isActualTransactionActive()) { "거래 수집 tick 은 트랜잭션 밖에서 불러야 합니다" }
        val at = clock.instant()
        if (!repository.hasWork(at)) return 0
        val scans = repository.claimScans(at, at + properties.lease, properties.claimBatchSize)
            .count {
                runCatching { collect.collect(it, clock) }
                    .onFailure { e -> log.warn("거래 수집 실패: scanId={}, exception={}", it.id, e.javaClass.simpleName) }
                    .isSuccess
            }
        val classified = classify.classifyReceived(properties.classifyBatchSize, clock)
        val applied = apply.applyDue(clock)
        if (scans + classified + applied > 0) {
            log.info(
                "거래 수집 tick 완료: scanCount={}, classifiedCount={}, appliedCount={}",
                scans,
                classified,
                applied,
            )
        }
        return scans + classified + applied
    }
}
