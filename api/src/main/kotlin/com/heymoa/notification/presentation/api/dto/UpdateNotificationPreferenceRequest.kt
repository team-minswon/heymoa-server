package com.heymoa.notification.presentation.api.dto

import com.heymoa.notification.domain.NotificationChannel
import com.heymoa.notification.domain.NotificationKind
import jakarta.validation.constraints.NotNull

data class UpdateNotificationPreferenceRequest(
    @field:NotNull val type: NotificationKind?,
    @field:NotNull val channel: NotificationChannel?,
    @field:NotNull val enabled: Boolean?,
)
