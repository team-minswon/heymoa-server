package com.heymoa.notification.application

import com.heymoa.notification.application.exception.NotificationNotFoundException
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock

@Service
class MarkNotificationReadService(
    private val notificationRepository: NotificationRepository,
    private val clock: Clock,
) {
    @Transactional
    operator fun invoke(notificationId: String, userId: String) {
        val notification = notificationRepository.findByIdForUpdate(notificationId)
            ?: throw NotificationNotFoundException()
        if (notification.userId != userId) {
            throw NotificationNotFoundException()
        }
        notification.markRead(clock.instant())
    }
}
