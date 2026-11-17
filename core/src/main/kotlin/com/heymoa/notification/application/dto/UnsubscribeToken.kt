package com.heymoa.notification.application.dto

import com.heymoa.notification.domain.NotificationKind

data class UnsubscribeToken(val userId: String, val kind: NotificationKind, val version: Int)
