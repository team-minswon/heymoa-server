package com.heymoa.notification.presentation.api.dto

import jakarta.validation.constraints.NotNull

/** `PUT /v1/notification-settings`. 두 전체 끄기를 함께 보낸다. */
data class UpdateNotificationMutesRequest(@field:NotNull val muteAll: Boolean?, @field:NotNull val muteEmail: Boolean?)
