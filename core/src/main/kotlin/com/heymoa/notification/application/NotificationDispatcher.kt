package com.heymoa.notification.application

import com.heymoa.notification.domain.Notification
import com.heymoa.notification.domain.NotificationChannel
import com.heymoa.notification.domain.NotificationKind
import com.heymoa.notification.domain.NotificationType
import com.heymoa.shared.application.ProductEvent
import com.heymoa.shared.application.ProductEventName
import com.heymoa.shared.application.ProductEvents
import com.heymoa.shared.application.UserEventHints
import com.heymoa.shared.application.afterCommit
import com.heymoa.shared.application.event.NotificationRequested
import com.heymoa.shared.domain.UserEventHint
import org.slf4j.LoggerFactory
import org.springframework.context.event.EventListener
import org.springframework.stereotype.Component

@Component
class NotificationDispatcher(
    private val notificationRepository: NotificationRepository,
    private val settings: NotificationSettingsHandler,
    private val productEvents: ProductEvents,
    private val hints: UserEventHints,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    @EventListener
    fun on(request: NotificationRequested) {
        val kind = NotificationKind.valueOf(request.kind)
        if (NotificationChannel.WEB !in kind.policy.channels) return
        val type = NotificationType.valueOf(kind.name)
        if (!settings.receives(request.recipientUserId, kind, NotificationChannel.WEB)) {
            log.info(
                "알림 생성 건너뜀: targetUserId={}, type={}, resourceId={}, reason=muted",
                request.recipientUserId,
                type,
                request.resourceId,
            )
            return
        }
        val notificationId = notificationRepository.insertIfAbsent(
            Notification.create(request.recipientUserId, type, request.resourceId, request.payload, request.dedupeKey),
        )
        if (notificationId == null) {
            log.info(
                "알림 생성 건너뜀: targetUserId={}, type={}, resourceId={}, reason=duplicate",
                request.recipientUserId,
                type,
                request.resourceId,
            )
            return
        }
        afterCommit {
            log.info(
                "알림 생성 완료: notificationId={}, targetUserId={}, type={}, resourceId={}",
                notificationId,
                request.recipientUserId,
                type,
                request.resourceId,
            )
        }
        hints.publishAfterCommit(UserEventHint.NotificationsChanged(request.recipientUserId))
        productEvents.record(
            ProductEvent(
                ProductEventName.NOTIFICATION_CREATED,
                request.recipientUserId,
                request.workspaceId,
                mapOf("type" to type.name.lowercase()),
            ),
        )
    }
}
