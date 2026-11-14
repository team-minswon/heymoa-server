package com.heymoa.billing.domain

/*
 * 결제 도메인의 상태와 허용 전이(PRO-75 `docs/issues/PRO-75-billing/contract.md` 「상태와 허용 전이」).
 *
 * 전이표가 정본이고 도메인 모델의 전이 메서드는 이 표를 `check` 로 지킨다. 표 밖 전이는 **프로그래밍 오류**다 — 사용자 요청이나
 * 늦은 결과로 날 수 있는 경합(이미 취소됐다, 이미 확정됐다)은 Service 가 잠근 행의 상태를 먼저 보고 업무 예외나 무효과로 가른 뒤에만
 * 전이 메서드를 부른다. 그래서 여기 `check` 가 터지면 고칠 것은 요청이 아니라 부르는 코드다.
 */

enum class SubscriptionStatus {
    FREE,
    ACTIVE,

    /**
     * 갱신 승인이 확정 거절돼 미납 유예 중이다(APP-1623). 갱신 cycle 은 열려 있고 결과 대기 지급이 Pro 를 잇는다. 유예 끝
     * (`Subscription.pastDueEndsAt`)까지 새 카드 등록이 그 cycle 을 다시 청구하고, 승인되면 ACTIVE, 끝나면 ENDED/UNPAID 다.
     */
    PAST_DUE,
    ENDED,
    ;

    fun canTransitionTo(next: SubscriptionStatus): Boolean = next in when (this) {
        FREE -> setOf(ACTIVE)

        ACTIVE -> setOf(PAST_DUE, ENDED)

        // 새 카드의 재청구 승인 · 유예 끝·해지
        PAST_DUE -> setOf(ACTIVE, ENDED)

        // 새 구매
        ENDED -> setOf(ACTIVE)
    }
}

/** 구독이 ENDED 로 닫힌 까닭. 화면 문구와 재구매 안내가 이것으로 갈린다. UNPAID 는 갱신 승인이 확정 거절된 뒤 미납 유예가 끝난 것이다. */
enum class SubscriptionClosedReason {
    REFUNDED,
    EXPIRED,
    UNPAID,
}

enum class CycleKind {
    PURCHASE,
    RENEWAL,
}

enum class CycleStatus {
    OPEN,
    PAID,
    ABANDONED,
    REFUNDED,
    ;

    fun canTransitionTo(next: CycleStatus): Boolean = next in when (this) {
        OPEN -> setOf(PAID, ABANDONED)
        PAID -> setOf(REFUNDED)
        ABANDONED, REFUNDED -> emptySet()
    }
}

/**
 * 승인 시도. UNKNOWN 은 사람이나 TTL 이 FAILED 로 바꾸지 않는다 — 조회 복구 claim(UNKNOWN → PROCESSING)으로만 확정한다.
 * 효과 슬롯([holdsEffectSlot])은 cycle 당 하나다(DB 부분 UNIQUE `uq_billing_payment_attempts_effect_slot`).
 */
enum class AttemptStatus {
    PENDING,
    PROCESSING,
    UNKNOWN,
    SUCCEEDED,
    FAILED,
    ;

    val holdsEffectSlot: Boolean get() = this != FAILED

    fun canTransitionTo(next: AttemptStatus): Boolean = next in when (this) {
        PENDING -> setOf(PROCESSING)

        // PENDING 은 「보내지 못했음」(승인 요청이 PG 에 닿지 않은 것이 확실함) 전용이다. 다음 실행 tick 이 같은 시도를 다시 보낸다
        PROCESSING -> setOf(SUCCEEDED, FAILED, UNKNOWN, PENDING)

        UNKNOWN -> setOf(PROCESSING)

        SUCCEEDED, FAILED -> emptySet()
    }
}

/**
 * 카드 등록. ISSUING 이후(발급 요청을 보냈을 수 있는 상태)는 TTL 로 닫지 않는다. [inProgress] 는 root 당 하나다
 * (DB 부분 UNIQUE `uq_billing_setups_in_progress`).
 *
 * ISSUE_REJECTED 는 설계 원문에 없던 값이다 — PG 가 발급을 **확정 거절**한 경우를 원격 고아 가능성이 남는 ISSUE_UNRECOVERABLE 과
 * 가르려고 더했다(contract.md 「현재 dev 와 설계의 차이」).
 */
enum class SetupStatus {
    /** 열렸고 카드 제출을 기다린다. */
    CREATED,

    /** 카드 제출 한 건이 선점해 빌키 발급을 보내는 중이다(요청 스레드). */
    ISSUING,
    ISSUED,
    ISSUE_REJECTED,

    /** 발급 응답을 잃었다. 다시 보내지 않고 닫는다 — 카드 정보를 보관하지 않아 재전송할 수 없다. 새 등록부터 한다. */
    ISSUE_UNKNOWN,
    CANCELED,
    EXPIRED,
    ;

    val inProgress: Boolean get() = this in IN_PROGRESS

    /** 아직 발급을 보내지 않아 취소·만료로 닫아도 되는가. */
    val closableBeforeStart: Boolean get() = this == CREATED

    fun canTransitionTo(next: SetupStatus): Boolean = next in when (this) {
        CREATED -> setOf(ISSUING, CANCELED, EXPIRED)
        ISSUING -> setOf(ISSUED, ISSUE_REJECTED, ISSUE_UNKNOWN)
        ISSUED, ISSUE_REJECTED, ISSUE_UNKNOWN, CANCELED, EXPIRED -> emptySet()
    }

    companion object {
        val IN_PROGRESS = setOf(CREATED, ISSUING)
    }
}

enum class SetupPurpose {
    PURCHASE,
    REPLACE,
}

enum class MethodStatus {
    CANDIDATE,
    ACTIVE,
    RETIRED,
    REVOKED,
    ;

    fun canTransitionTo(next: MethodStatus): Boolean = next in when (this) {
        CANDIDATE -> setOf(ACTIVE)
        ACTIVE -> setOf(RETIRED, REVOKED)
        RETIRED, REVOKED -> emptySet()
    }
}

/**
 * 환불은 승인 시도와 같은 꼴이다. UNKNOWN 을 FAILED 로 바꾸는 경로는 없다. 효과 슬롯([holdsEffectSlot])은 원 승인 한 건당 하나다
 * (DB 부분 UNIQUE `uq_billing_refunds_effect_slot`, origin 합산).
 */
enum class RefundStatus {
    PENDING,
    PROCESSING,
    UNKNOWN,
    SUCCEEDED,
    FAILED,
    ;

    val holdsEffectSlot: Boolean get() = this != FAILED

    fun canTransitionTo(next: RefundStatus): Boolean = next in when (this) {
        PENDING -> setOf(PROCESSING)
        PROCESSING -> setOf(SUCCEEDED, FAILED, UNKNOWN)
        UNKNOWN -> setOf(PROCESSING)
        SUCCEEDED, FAILED -> emptySet()
    }
}

enum class RefundOrigin {
    /** 문의를 받은 운영자가 실행한 전액 환불(`RequestOperatorRefundService`). 사용자 환불 명령은 없다(2026-11-11). */
    OPERATOR,
    RECONCILIATION,
    COMPENSATION,
}

/** 만료는 UPDATE 하지 않는다 — 조회 때 `[startsAt, endsAt)` 로 판정한다. */
enum class GrantStatus {
    ACTIVE,
    REVOKED,
    ;

    fun canTransitionTo(next: GrantStatus): Boolean = this == ACTIVE && next == REVOKED
}

enum class GrantSourceKind {
    FREE,
    PAID,

    /**
     * 갱신 승인의 결과를 기다리는 동안의 무제한 권한(APP-1559). 갱신 cycle 하나에 하나이고 그 cycle 이 OPEN 인 동안만 유효하다 — 승인되면
     * PAID 가 이어받는다. 확정 거절돼도 cycle 은 미납 유예(PAST_DUE) 동안 열려 있어 이 지급이 Pro 를 잇고, 유예가 끝나 cycle 을 닫을 때 회수한다(APP-1623).
     */
    RENEWAL_PENDING,
    ;

    /** 유료 권한(무제한)인가. 사용량·조회는 PAID 를 먼저, 없으면 RENEWAL_PENDING 을 본다. */
    val paidLike: Boolean get() = this == PAID || this == RENEWAL_PENDING
}

/** 명령 멱등 기록의 업무 종류. DB 에 CHECK 를 두지 않는다 — 명령이 늘 때마다 마이그레이션을 만들지 않으려고. */
enum class BillingOperation {
    CREATE_SETUP,
    CANCEL_SETUP,
    CANCEL_SUBSCRIPTION,
    RESUME_SUBSCRIPTION,
    REQUEST_REFUND,
}

/**
 * 시험 결제가 실제 카드에 무엇을 하는가. contract 의 PG 어댑터가 선언하고(`BillingProviderPort.testPaymentNotice`, 모드로 추론하지 않는다)
 * setup 에 snapshot 한다. 브라우저가 고르지 않는다.
 */
enum class TestPaymentNotice {
    SIMULATED_NO_CHARGE,
}
