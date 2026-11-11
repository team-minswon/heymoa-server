package com.heymoa.billing.domain

import java.security.MessageDigest
import java.time.Instant

/**
 * 거래 대사의 수집 절반(APP-1561). scan 하나는 한 상점(scope)의 고정 기간을 한 번 훑는 일이고, 거래 하나는 staging 행 하나다.
 * 수집 완료([ScanStatus.COMPLETED])와 금전 반영은 다른 checkpoint 다 — 분류([RemoteTransactionStatus])와 그 뒤의 적용은 staging 행이 갖는다.
 */
enum class ScanStatus {
    /** 다음 페이지를 기다린다(예정 시각 [TransactionScan.nextAttemptAt] 부터 집는다). */
    PENDING,

    /** 작업자가 집었다(리스 [TransactionScan.leaseUntil]). 리스가 지나면 다른 작업자가 다시 집는다. */
    PROCESSING,

    /** PG 가 「더 없음」을 알렸다. */
    COMPLETED,

    /** cursor 가 전진하지 않거나, 기간·상점·조회 조건이 어긋났다. 사람이 원인을 보고 같은 기간의 새 scan 을 만든다. */
    BLOCKED,
}

enum class RemoteTransactionStatus {
    /** 저장만 했고 아직 우리 기록과 맞대 보지 않았다. */
    RECEIVED,

    /** 우리 시도·환불이 이미 같은 사실을 안다. 할 일이 없다. */
    MATCHED,

    /** 우리가 모르는 승인·취소다. 적용 작업자가 PG 단건 조회로 확정하기를 기다린다(다시 볼 시각 `next_apply_at`). */
    PENDING_APPLY,

    /** 적용 작업자가 집었다(리스). 리스가 지나면 다른 작업자가 다시 집고, 옛 작업자의 결과는 버려진다. */
    APPLYING,

    /** 단건 조회로 확정한 사실을 기존 결과 handler 로 반영했거나, 이미 다른 경로가 반영해 할 일이 없었다([RemoteApplyCode]). */
    APPLIED,

    /** 미매칭·금액/통화 모순·부분 취소·같은 키 다른 내용, 또는 적용 중 조회가 목록과 어긋났거나 한도를 넘었다. 자동 적용하지 않는다. */
    QUARANTINED,
}

/** 적용 작업자가 행을 닫은 까닭(`apply_code`). 분류 까닭([RemoteTransactionReason])은 그대로 둔다. */
enum class RemoteApplyCode {
    /** 이 작업자가 금전 효과(승인 반영·환불 확정)를 만들었다. */
    EFFECT_APPLIED,

    /** 일반 복구·환불 worker 가 먼저 같은 사실을 반영했다. 효과 없음. */
    ALREADY_SETTLED,

    /** 단건 조회가 목록과 다른 사실(승인 아님·다른 결제/취소 키)을 줬다. 효과 없음, 시도 수동 확인. */
    LOOKUP_MISMATCH,

    /** 조회가 한도까지 결과 불명·NotFound 였다. 효과 없음, 시도 수동 확인. */
    LOOKUP_EXHAUSTED,

    /** 결과 handler 가 반영하지 않고 격리했다(금액 불일치·거절 뒤 승인 등). handler 가 세운 수동 확인을 따른다. */
    APPLY_CONTRADICTION,
}

/** 분류 까닭. 로그·보고서의 `reason` 이다. */
enum class RemoteTransactionReason {
    UNKNOWN_APPROVAL,
    UNKNOWN_CANCEL,
    UNMATCHED,
    KEY_MISMATCH,
    AMOUNT_MISMATCH,
    CURRENCY_MISMATCH,
    PARTIAL_CANCEL,
    UNSUPPORTED_STATUS,
    FINGERPRINT_CONFLICT,
}

/** scan 을 멈춘 까닭([ScanStatus.BLOCKED] 의 error_code). 페이지를 못 읽은 일시 오류는 `ProviderUnknownReason` 이름을 쓴다. */
enum class ScanBlockReason {
    CURSOR_NOT_ADVANCING,
    OUT_OF_WINDOW,
    SCOPE_MISMATCH,
    QUERY_FINGERPRINT_MISMATCH,
    CURSOR_REJECTED,
    COVERAGE_EXPIRED,
    NO_ADAPTER,
}

/**
 * PG 에 묻는 고정 조건. scan 을 만든 뒤 바뀌지 않는다 — [fingerprint] 가 달라지면 저장된 cursor 로 이어 가지 않는다.
 * 시작은 window_start 가 아니라 실제로 조회할 수 있는 [coverageStart] 다.
 */
data class TransactionQuery(
    val scope: ProviderScope,
    val coverageStart: Instant,
    val windowEnd: Instant,
    val pageLimit: Int,
    val contractVersion: String,
) {
    fun fingerprint(): String = sha256Hex(
        listOf(scope.provider, scope.mode, scope.merchantId, coverageStart, windowEnd, pageLimit, contractVersion)
            .joinToString("|"),
    )
}

data class TransactionScan(
    val id: String,
    val scope: ProviderScope,
    val windowStart: Instant,
    val windowEnd: Instant,
    val coverageStart: Instant,
    val pageLimit: Int,
    val requestContractVersion: String,
    val queryFingerprint: String,
    val startingAfter: String?,
    val cursorOccurredAt: Instant?,
    val pageNumber: Int,
    val fetchedCount: Long,
    val insertedCount: Long,
    val status: ScanStatus,
    val claimGeneration: Long,
    val leaseUntil: Instant?,
    val nextAttemptAt: Instant?,
    val errorCode: String?,
    val completedAt: Instant?,
) {
    fun query(contractVersion: String = requestContractVersion) =
        TransactionQuery(scope, coverageStart, windowEnd, pageLimit, contractVersion)

    /** PG 의 조회 가능 범위 밖이라 「거래 없음」으로 증명하지 못한 앞부분. 없으면 null. */
    val coverageGap: Pair<Instant, Instant>? get() = (windowStart to coverageStart).takeIf {
        coverageStart > windowStart
    }
}

/**
 * PG 거래 기록 하나(정제한 값). [occurredAt]·[remoteKey] 오름차순이 페이지 순서다. 카드·고객 키·영수증 주소는 담지 않는다.
 * [merchantId] 는 PG 가 거래에 실어 준 상점(토스 `mId`)이고 주지 않으면 null 이다.
 */
data class RemoteTransaction(
    val remoteKey: String,
    val paymentKey: String?,
    val orderId: String?,
    val status: String,
    val amount: Long,
    val currency: String,
    val occurredAt: Instant,
    val merchantId: String? = null,
) {
    fun financialFingerprint(): String =
        sha256Hex(listOf(paymentKey, orderId, status, amount, currency, occurredAt).joinToString("|"))
}

internal fun sha256Hex(value: String): String =
    MessageDigest.getInstance("SHA-256").digest(value.toByteArray()).joinToString("") { "%02x".format(it) }
