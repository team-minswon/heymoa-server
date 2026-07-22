package com.heymoa.notification.application

import com.heymoa.notification.application.dto.NotificationProjection

interface NotificationQueryDao {
    fun findRecentByUserId(userId: String, limit: Long): List<NotificationProjection>

    fun countUnreadByUserId(userId: String): Long
}
