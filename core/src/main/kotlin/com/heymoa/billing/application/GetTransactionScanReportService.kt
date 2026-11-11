package com.heymoa.billing.application

import com.heymoa.billing.domain.RemoteTransactionStatus
import com.heymoa.billing.domain.TransactionScan
import org.springframework.stereotype.Service

/**
 * scan 하나의 읽기 전용 보고(APP-1561): 기간·상점·coverage gap·마지막 cursor·수집 상태(scan 자체)와, 이 scan 이 처음 본 staging 행의 분류별 건수.
 * 수집 완료와 금전 반영 완료는 따로 본다 — COMPLETED 여도 PENDING_APPLY·QUARANTINED 가 남을 수 있다. 이미 다른 scan 이 본 거래(중복)는
 * [TransactionScan.fetchedCount] 에만 들어가고 건수표에는 안 들어간다.
 */
@Service
class GetTransactionScanReportService(private val repository: TransactionCollectionRepository) {
    operator fun invoke(scanId: String): TransactionScanReport? = repository.findScan(scanId)?.let {
        TransactionScanReport(it, repository.countStagedByStatus(scanId))
    }
}

data class TransactionScanReport(val scan: TransactionScan, val stagedByStatus: Map<RemoteTransactionStatus, Long>)
