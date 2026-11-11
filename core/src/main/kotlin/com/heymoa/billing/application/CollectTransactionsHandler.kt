package com.heymoa.billing.application

import com.heymoa.billing.domain.ScanBlockReason
import com.heymoa.billing.domain.ScanStatus
import com.heymoa.billing.domain.TransactionScan
import com.heymoa.shared.infra.BillingCollectionProperties
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Component
import org.springframework.transaction.support.TransactionTemplate
import java.time.Clock
import java.time.Instant

/**
 * 집힌(claim) scan 하나를 페이지 단위로 읽는다. **TX 밖에서 부른다.** 페이지마다 「PG 조회(TX 밖) → 검증 → 저장 TX」다.
 *
 * 저장 TX 는 scan 행을 잠근 뒤 세대·원 cursor 가 그대로일 때만(NULL-safe) **staging 저장과 다음 cursor 를 함께** 커밋한다 — 둘이 다른 TX 면
 * 그 사이에 죽었을 때 거래가 빠지거나(cursor 만 전진) 다시 읽는다. 다시 읽는 쪽은 원격 키 UNIQUE 가 흡수한다. 이 TX 에서 결제 root 를 잠그거나
 * PG 를 다시 부르거나 금전 결과를 반영하지 않는다(분류는 [ClassifyRemoteTransactionsHandler], 적용은 후속).
 *
 * 끝은 PG 가 「더 없음」을 알릴 때뿐이다. 새로 넣은 것이 0건이거나 중복뿐이거나 짧은 페이지라는 이유로 끝내지 않는다. cursor 가 전진하지
 * 않거나 되돌아오면(정렬 위반) 완료가 아니라 BLOCKED 로 멈추고 WARN 을 남긴다. 페이지를 못 읽으면 cursor 를 그대로 두고 나중에 다시 묻는다.
 */
@Component
class CollectTransactionsHandler(
    private val ports: List<BillingTransactionListPort>,
    private val repository: TransactionCollectionRepository,
    private val properties: BillingCollectionProperties,
    private val transactionTemplate: TransactionTemplate,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    fun collect(claimed: TransactionScan, clock: Clock) {
        var scan = claimed
        repeat(properties.pagesPerClaim) {
            scan = page(scan, clock) ?: return
        }
        // 한 번에 너무 오래 쥐지 않는다. 같은 cursor 에서 다음 tick 이 이어 간다
        write(
            scan,
            ScanUpdate(ScanStatus.PENDING, scan.startingAfter, scan.cursorOccurredAt, nextAttemptAt = clock.instant()),
            clock,
        )
    }

    /** 다음 페이지를 이어 읽을 scan(같은 claim)을 돌려준다. 끝났거나 멈췄거나 남에게 넘어갔으면 null. */
    private fun page(scan: TransactionScan, clock: Clock): TransactionScan? {
        val port = ports.firstOrNull { it.provider == scan.scope.provider }
            ?: return block(scan, ScanBlockReason.NO_ADAPTER, clock)
        if (port.merchantScope != scan.scope) return block(scan, ScanBlockReason.SCOPE_MISMATCH, clock)
        // 조건이 하나라도 바뀌었으면 이 cursor 는 다른 질문의 cursor 다
        if (scan.query(port.requestContractVersion).fingerprint() != scan.queryFingerprint) {
            return block(scan, ScanBlockReason.QUERY_FINGERPRINT_MISMATCH, clock)
        }
        val lookback = port.lookback(scan.scope)
        if (lookback != null && scan.coverageStart < clock.instant() - lookback) {
            return block(scan, ScanBlockReason.COVERAGE_EXPIRED, clock)
        }
        val result = port.listTransactions(
            ListTransactionsRequest(scan.scope, scan.coverageStart, scan.windowEnd, scan.startingAfter, scan.pageLimit),
        )
        return when (result) {
            is TransactionPageResult.Unreadable -> {
                log.warn("거래 수집 페이지 조회 실패: scanId={}, page={}, reason={}", scan.id, scan.pageNumber + 1, result.reason)
                write(
                    scan,
                    ScanUpdate(
                        ScanStatus.PENDING,
                        scan.startingAfter,
                        scan.cursorOccurredAt,
                        nextAttemptAt = clock.instant() + properties.retryAfter,
                        errorCode = result.reason.name,
                    ),
                    clock,
                )
                null
            }

            is TransactionPageResult.Rejected -> block(scan, ScanBlockReason.CURSOR_REJECTED, clock)

            is TransactionPageResult.Page -> store(scan, result, clock)
        }
    }

    private fun store(scan: TransactionScan, page: TransactionPageResult.Page, clock: Clock): TransactionScan? {
        val transactions = page.transactions
        invalid(scan, page)?.let { return block(scan, it, clock) }
        val last = transactions.lastOrNull()
        val now = clock.instant()
        val update = ScanUpdate(
            status = if (page.exhausted) ScanStatus.COMPLETED else ScanStatus.PROCESSING,
            startingAfter = last?.remoteKey ?: scan.startingAfter,
            cursorOccurredAt = last?.occurredAt ?: scan.cursorOccurredAt,
            pagesAdded = 1,
            fetchedAdded = transactions.size,
            leaseUntil = if (page.exhausted) null else now + properties.lease,
        )
        var inserted = 0
        val committed = transactionTemplate.execute {
            if (!repository.lockIfCurrent(scan.id, scan.claimGeneration, scan.startingAfter)) return@execute null
            inserted = repository.stage(scan.id, scan.scope, transactions, now)
            repository.updateScan(scan.id, update.copy(insertedAdded = inserted), now)
            repository.findScan(scan.id)
        }
        if (committed == null) {
            log.info("거래 수집 페이지 저장 건너뜀: scanId={}, page={}, reason={}", scan.id, scan.pageNumber + 1, "stale_claim")
            return null
        }
        log.info(
            "거래 수집 페이지 저장 완료: scanId={}, page={}, count={}, insertedCount={}, status={}",
            scan.id,
            committed.pageNumber,
            transactions.size,
            inserted,
            committed.status,
        )
        return committed.takeIf { it.status == ScanStatus.PROCESSING }
    }

    /**
     * 페이지가 이 scan 의 질문에 맞는 답인지. 거래가 기간 밖이거나 다른 상점이거나, `(occurredAt, remoteKey)` 가 cursor 뒤에서 엄격히
     * 오름차순이 아니거나, 끝이 아닌데 다음 cursor 가 마지막 거래 키가 아니면(전진하지 않으면) 멈출 까닭을 돌려준다.
     */
    private fun invalid(scan: TransactionScan, page: TransactionPageResult.Page): ScanBlockReason? {
        val transactions = page.transactions
        if (transactions.any { it.occurredAt < scan.coverageStart || it.occurredAt >= scan.windowEnd }) {
            return ScanBlockReason.OUT_OF_WINDOW
        }
        if (transactions.any { it.merchantId != null && it.merchantId != scan.scope.merchantId }) {
            return ScanBlockReason.SCOPE_MISMATCH
        }
        val cursor = scan.startingAfter?.let { Position(requireNotNull(scan.cursorOccurredAt), it) }
        val positions = listOfNotNull(cursor) + transactions.map { Position(it.occurredAt, it.remoteKey) }
        if (positions.zipWithNext().any { (a, b) -> a >= b }) return ScanBlockReason.CURSOR_NOT_ADVANCING
        if (!page.exhausted && (transactions.isEmpty() || page.nextCursor != transactions.last().remoteKey)) {
            return ScanBlockReason.CURSOR_NOT_ADVANCING
        }
        return null
    }

    private fun block(scan: TransactionScan, reason: ScanBlockReason, clock: Clock): TransactionScan? {
        log.warn("거래 수집 중단: scanId={}, page={}, reason={}", scan.id, scan.pageNumber + 1, reason)
        write(
            scan,
            ScanUpdate(ScanStatus.BLOCKED, scan.startingAfter, scan.cursorOccurredAt, errorCode = reason.name),
            clock,
        )
        return null
    }

    /** cursor 는 그대로 두고 상태만 바꾼다. 남이 이미 다시 집었으면 아무것도 하지 않는다. */
    private fun write(scan: TransactionScan, update: ScanUpdate, clock: Clock) {
        transactionTemplate.executeWithoutResult {
            if (repository.lockIfCurrent(scan.id, scan.claimGeneration, scan.startingAfter)) {
                repository.updateScan(scan.id, update, clock.instant())
            }
        }
    }

    private data class Position(val at: Instant, val key: String) : Comparable<Position> {
        override fun compareTo(other: Position): Int = compareValuesBy(this, other, Position::at, Position::key)
    }
}
