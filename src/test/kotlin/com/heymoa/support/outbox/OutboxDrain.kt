package com.heymoa.support.outbox

import com.heymoa.outbox.application.PublishOutboxHandler
import org.springframework.stereotype.Component

@Component
class OutboxDrain(private val publishOutboxHandler: PublishOutboxHandler) {
    operator fun invoke() {
        repeat(LIMIT) { if (!publishOutboxHandler.publishNext()) return }
        throw AssertionError("아웃박스가 ${LIMIT}건 안에 안 비었습니다")
    }

    private companion object {
        const val LIMIT = 100
    }
}
