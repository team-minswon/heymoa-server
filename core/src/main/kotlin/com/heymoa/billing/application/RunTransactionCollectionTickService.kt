package com.heymoa.billing.application

import com.heymoa.shared.infra.BillingCollectionProperties
import com.heymoa.shared.infra.BillingProperties
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import org.springframework.transaction.support.TransactionSynchronizationManager
import java.time.Clock

/**
 * 거래 대사의 분류·적용 tick(APP-1561). 수집([CollectTransactionsService])이 저장한 분류 전 staging 행을 분류한 뒤, 적용 대기 행을 PG 단건 조회로
 * 확정해 반영한다. 할 일이 없으면 「할 일이 있나」 SQL 한 번으로 끝난다. 수집은 하루 한 번이라 이 tick 과 간격이 따로다.
 *
 * **트랜잭션 밖에서만 부른다**(claim·PG 조회·저장은 각자). 처리한 행 수를 돌려준다.
 */
@Service
class RunTransactionCollectionTickService(
    private val repository: TransactionCollectionRepository,
    private val classify: ClassifyRemoteTransactionsHandler,
    private val apply: ApplyRemoteTransactionsHandler,
    private val properties: BillingCollectionProperties,
    private val billing: BillingProperties,
    private val clock: Clock,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    operator fun invoke(clock: Clock = this.clock): Int {
        check(!TransactionSynchronizationManager.isActualTransactionActive()) { "거래 수집 tick 은 트랜잭션 밖에서 불러야 합니다" }
        // 목록이 비면 결제 기능이 꺼져 있다(운영 기본값). SQL 없이 끝낸다
        if (billing.enforcedWorkspaceIds.isEmpty()) return 0
        if (!repository.hasWork(clock.instant())) return 0
        val classified = classify.classifyReceived(properties.classifyBatchSize, clock)
        val applied = apply.applyDue(clock)
        if (classified + applied > 0) {
            log.info("거래 수집 tick 완료: classifiedCount={}, appliedCount={}", classified, applied)
        }
        return classified + applied
    }
}
