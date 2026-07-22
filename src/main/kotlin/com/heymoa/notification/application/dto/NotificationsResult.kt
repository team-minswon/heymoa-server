package com.heymoa.notification.application.dto

data class NotificationsResult(val items: List<NotificationProjection>, val unreadCount: Long)
