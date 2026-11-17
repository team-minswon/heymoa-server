package com.heymoa.notification.application

import com.heymoa.notification.application.dto.UnsubscribeToken
import com.heymoa.notification.domain.NotificationKind

interface UnsubscribeTokenPort {
    fun issue(userId: String, kind: NotificationKind, version: Int): String

    fun read(token: String): UnsubscribeToken
}
