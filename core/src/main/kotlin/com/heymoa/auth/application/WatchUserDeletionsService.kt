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

/**
 * 탈퇴 정리를 지켜본다(PRO-69, APP-1382). 미처리 수 지표를 갈아 끼우고, 오래 남았는데 진행 중인 `USER_DELETED` 가 없는 것(재시도를
 * 다 써서 격리됐다)은 다시 건다.
 */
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
