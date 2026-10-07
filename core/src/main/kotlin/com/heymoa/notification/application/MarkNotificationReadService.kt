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
        // 도메인 모델은 영속 컨텍스트에 붙어 있지 않다 — 변경 감지가 아니라 명시 저장으로 반영한다
        notificationRepository.save(notification)
    }
}
