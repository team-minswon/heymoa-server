package com.heymoa.billing.domain

enum class SubscriptionStatus {
    FREE,
    ACTIVE,

    PAST_DUE,
    ENDED,
    ;

    fun canTransitionTo(next: SubscriptionStatus): Boolean = next in when (this) {
        FREE -> setOf(ACTIVE)
        ACTIVE -> setOf(PAST_DUE, ENDED)
        PAST_DUE -> setOf(ACTIVE, ENDED)
        ENDED -> setOf(ACTIVE)
    }
}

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
        PROCESSING -> setOf(SUCCEEDED, FAILED, UNKNOWN, PENDING)
        UNKNOWN -> setOf(PROCESSING)
        SUCCEEDED, FAILED -> emptySet()
    }
}

enum class SetupStatus {
    CREATED,

    ISSUING,
    ISSUED,
    ISSUE_REJECTED,

    ISSUE_UNKNOWN,
    CANCELED,
    EXPIRED,
    ;

    val inProgress: Boolean get() = this in IN_PROGRESS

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
    OPERATOR,
    RECONCILIATION,
    COMPENSATION,
}

enum class GrantStatus {
    ACTIVE,
    REVOKED,
    ;

    fun canTransitionTo(next: GrantStatus): Boolean = this == ACTIVE && next == REVOKED
}

enum class GrantSourceKind {
    FREE,
    PAID,

    RENEWAL_PENDING,
    ;

    val paidLike: Boolean get() = this == PAID || this == RENEWAL_PENDING
}

enum class BillingOperation {
    CREATE_SETUP,
    CANCEL_SETUP,
    CANCEL_SUBSCRIPTION,
    RESUME_SUBSCRIPTION,
    REQUEST_REFUND,
}

enum class TestPaymentNotice {
    SIMULATED_NO_CHARGE,
}
