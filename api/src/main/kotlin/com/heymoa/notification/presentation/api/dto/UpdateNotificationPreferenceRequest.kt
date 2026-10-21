package com.heymoa.notification.presentation.api.dto

import com.heymoa.notification.domain.NotificationChannel
import com.heymoa.notification.domain.NotificationKind
import jakarta.validation.constraints.NotNull

/** `PUT /v1/notification-settings/items`. (종류, 채널) 하나의 값. */
data class UpdateNotificationPreferenceRequest(
    @field:NotNull val type: NotificationKind?,
    @field:NotNull val channel: NotificationChannel?,
    @field:NotNull val enabled: Boolean?,
)
