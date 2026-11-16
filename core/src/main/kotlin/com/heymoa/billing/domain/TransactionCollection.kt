package com.heymoa.billing.domain

import com.heymoa.shared.domain.SERVICE_ZONE
import java.security.MessageDigest
import java.time.Instant
import java.time.LocalDate

/**
 * 거래 대사(APP-1561). PG 거래 기록 하나가 staging 행 하나다. 수집은 닫힌 날을 하루씩 통째로 읽어 upsert 할 뿐 이어 읽기 상태를 갖지 않고,
 * 분류([RemoteTransactionStatus])와 그 뒤의 적용은 staging 행이 갖는다.
 */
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

/** 반대 방향 대사(APP-1658)의 대상 종류. */
enum class ListGapKind {
    ATTEMPT,
    REFUND,
}

/** 목록에 짝이 없는 우리 승인·환불을 단건 조회로 확인한 결과(`billing_list_gap_checks.outcome`). */
enum class ListGapOutcome {
    /** 목록에는 없지만 조회가 같은 사실을 확인했다. 목록 누락이라 효과 없이 일치로 닫는다. */
    FOUND,

    /** 조회가 없다고 했거나 다른 사실을 줬다. 자동으로 고치지 않고 수동 확인을 세운다. */
    QUARANTINED,
}

/** [ListGapOutcome.QUARANTINED] 의 까닭. 로그·보고서의 `reason` 이다. */
enum class ListGapReason {
    /** 조회가 그런 승인·취소를 못 찾았다. */
    LOOKUP_NOT_FOUND,

    /** 조회가 거절(승인 아님·취소 거절)을 줬다. */
    LOOKUP_REJECTED,

    /** 조회가 다른 결제 키·취소 키를 줬다. */
    KEY_MISMATCH,

    /** 조회한 승인 금액이 우리 기록과 다르다. */
    AMOUNT_MISMATCH,

    /** PG 에서 취소된 승인인데 우리에게 그 취소(환불)가 없다. */
    CANCELED,
}

/**
 * 거래 목록의 날짜(APP-1585, D04 7번). 날짜는 한국 날짜이고, 수집이 「어제」를 정하는 곳은 여기 하나다.
 */
object TransactionDays {
    fun of(at: Instant): LocalDate = LocalDate.ofInstant(at, SERVICE_ZONE)

    /** 수집이 읽는 날: 어제부터 [count] 일, 최근 날 먼저. 오늘은 아직 닫히지 않아(목록 순서가 읽는 중에 바뀐다) 읽지 않는다. */
    fun closed(now: Instant, count: Int): List<LocalDate> = (1..count).map { of(now).minusDays(it.toLong()) }
}

/**
 * PG 거래 기록 하나(정제한 값). 카드·고객 키·영수증 주소는 담지 않는다.
 * [merchantId] 는 PG 가 거래에 실어 준 상점이고 주지 않으면 null 이다.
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
