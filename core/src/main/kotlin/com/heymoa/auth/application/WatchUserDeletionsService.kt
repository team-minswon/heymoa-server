package com.heymoa.auth.application

import com.heymoa.outbox.application.OutboxEventRepository
import com.heymoa.outbox.domain.OutboxEvent
import com.heymoa.shared.infra.DeletionMetrics
import com.heymoa.user.domain.UserOutboxEvent
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.Duration

@Service
class WatchUserDeletionsService(
    private val store: UserDataPurgePort,
    private val outbox: OutboxEventRepository,
    private val metrics: DeletionMetrics,
    private val clock: Clock,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    @Transactional
    operator fun invoke(stalledAfter: Duration) {
        val now = clock.instant()
        metrics.unpurgedUsers(store.unpurgedCount())
        store.stalled(now.minus(stalledAfter)).forEach { userId ->
            outbox.save(
                OutboxEvent.of(
                    eventType = UserOutboxEvent.USER_DELETED.name,
                    aggregateId = userId,
                    payload = mapOf("userId" to userId),
                    now = now,
                ),
            )
            log.warn("탈퇴 개인 데이터 정리 재개 완료: userId={}, reason=stalled", userId)
        }
    }
}
