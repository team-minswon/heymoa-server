package com.heymoa.billing.application

import com.heymoa.billing.application.exception.BillingNotAvailableException
import com.heymoa.billing.domain.ScanStatus
import com.heymoa.billing.domain.TransactionQuery
import com.heymoa.billing.domain.TransactionScan
import com.heymoa.shared.domain.BillingProvider
import com.heymoa.shared.infra.BillingCollectionProperties
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.Instant

/**
 * 한 상점의 고정 기간 `[windowStart, windowEnd)` 를 훑는 scan 을 만든다(내부 명령, APP-1561 — 고객·운영 화면 진입점은 없다).
 * 상점은 그 provider 어댑터가 선언한 scope 다. 같은 기간을 다시 훑으려면 새 scan 을 만든다(cursor NULL 부터, 기간 UNIQUE 없음).
 *
 * 기간 끝은 지금보다 늦을 수 없다 — 끝을 미래로 두면 그 사이 생길 거래를 못 본 채 완료된다. PG 의 조회 가능 범위([BillingTransactionListPort.lookback])
 * 보다 오래된 앞부분은 묻지 않고 coverage gap 으로 남긴다(「거래 없음」의 증거가 아니다). 전부 범위 밖이면 묻지 않고 완료로 만든다.
 */
@Service
class CreateTransactionScanService(
    private val ports: List<BillingTransactionListPort>,
    private val repository: TransactionCollectionRepository,
    private val properties: BillingCollectionProperties,
    private val clock: Clock,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    @Transactional
    operator fun invoke(
        provider: BillingProvider,
        windowStart: Instant,
        windowEnd: Instant,
        // 기본값을 프로퍼티로 두면 @Transactional 프록시의 기본 인자 함수가 빈 필드를 읽는다
        pageLimit: Int? = null,
    ): TransactionScan {
        val now = clock.instant()
        val limit = pageLimit ?: properties.pageLimit
        require(windowStart < windowEnd && windowEnd <= now) {
            "수집 기간이 올바르지 않습니다: [$windowStart, $windowEnd), now=$now"
        }
        require(limit > 0) { "페이지 크기는 양수여야 합니다: $limit" }
        val port = ports.firstOrNull { it.provider == provider } ?: throw BillingNotAvailableException()
        val scope = port.merchantScope ?: throw BillingNotAvailableException()
        val coverageStart = port.lookback(scope)?.let { maxOf(windowStart, minOf(windowEnd, now - it)) } ?: windowStart
        val query = TransactionQuery(scope, coverageStart, windowEnd, limit, port.requestContractVersion)
        val status = if (coverageStart == windowEnd) ScanStatus.COMPLETED else ScanStatus.PENDING
        val scan = repository.createScan(query, windowStart, status, now)
        log.info(
            "거래 수집 scan 생성 완료: scanId={}, provider={}, mode={}, coverageGap={}, status={}",
            scan.id,
            scope.provider,
            scope.mode,
            scan.coverageGap != null,
            scan.status,
        )
        return scan
    }
}
