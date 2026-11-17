package com.heymoa.notification.application

import com.heymoa.shared.application.UserEventHints
import com.heymoa.shared.application.afterCommit
import com.heymoa.shared.domain.UserEventHint
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.Instant

@Service
class MarkAllNotificationsReadService(
    private val notificationRepository: NotificationRepository,
    private val clock: Clock,
    private val hints: UserEventHints,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    @Transactional
    operator fun invoke(userId: String, upTo: Instant): Int {
        val now = clock.instant()
        val changed = notificationRepository.markAllRead(userId, minOf(upTo, now), now)
        if (changed > 0) {
            hints.publishAfterCommit(UserEventHint.NotificationsChanged(userId))
            afterCommit { log.info("알림 모두 읽음 완료: userId={}, count={}", userId, changed) }
        }
        return changed
    }
}
