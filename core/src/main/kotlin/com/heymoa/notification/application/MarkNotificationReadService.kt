package com.heymoa.notification.application

import com.heymoa.notification.application.exception.NotificationNotFoundException
import com.heymoa.shared.application.UserEventHints
import com.heymoa.shared.domain.UserEventHint
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock

@Service
class MarkNotificationReadService(
    private val notificationRepository: NotificationRepository,
    private val clock: Clock,
    private val hints: UserEventHints,
) {
    @Transactional
    operator fun invoke(notificationId: String, userId: String) {
        val notification = notificationRepository.findByIdForUpdate(notificationId)
            ?: throw NotificationNotFoundException()
        if (notification.userId != userId) {
            throw NotificationNotFoundException()
        }
        notification.markRead(clock.instant())
        notificationRepository.save(notification)
        hints.publishAfterCommit(UserEventHint.NotificationsChanged(userId))
    }
}
