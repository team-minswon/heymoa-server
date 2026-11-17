package com.heymoa.agentchat.domain

enum class TurnFailureCode(val retryable: Boolean) {
    TURN_TIMEOUT(true),

    UPSTREAM_ERROR(true),

    UPSTREAM_REJECTED(false),

    /** legacy 입니다. 새로 만들어지는 경로는 없지만 이 코드로 굳은 옛 행이 있어 지우지 않습니다. */
    APPROVAL_EXPIRED(true),

    STREAM_INTERRUPTED(true),

    CAPACITY_EXCEEDED(true),

    SERVICE_RESTARTING(true),

    INTERNAL_ERROR(false),
}
