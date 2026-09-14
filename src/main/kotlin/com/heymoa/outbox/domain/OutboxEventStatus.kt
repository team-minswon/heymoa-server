package com.heymoa.outbox.domain

enum class OutboxEventStatus {
    PENDING,

    PUBLISHED,

    /**
     * 재시도 상한을 넘겨 격리됐다. **이 표의 DLQ 다** -- 사람이 `PENDING` 으로 되돌리기
     * 전까지 poller 가 안 집는다.
     */
    FAILED,
}
