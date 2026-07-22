package com.heymoa.notification.application

import com.heymoa.notification.domain.Notification
import org.springframework.stereotype.Component

@Component
class AppendNotificationHandler(private val notificationRepository: NotificationRepository) {
    fun appendWorkspaceInvitation(recipientUserId: String, invitationId: String): Notification =
        notificationRepository.save(Notification.workspaceInvitation(recipientUserId, invitationId))
}
