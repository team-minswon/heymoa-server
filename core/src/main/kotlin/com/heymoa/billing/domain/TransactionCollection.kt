package com.heymoa.billing.domain

import java.security.MessageDigest
import java.time.Instant

/**
 * 거래 대사(APP-1561). PG 거래 기록 하나가 staging 행 하나다. 수집은 최근 기간을 통째로 읽어 upsert 할 뿐 진행 상태를 갖지 않고,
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
