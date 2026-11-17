package com.heymoa.notification.presentation.api.dto

import jakarta.validation.constraints.NotNull

data class UpdateNotificationMutesRequest(@field:NotNull val muteAll: Boolean?, @field:NotNull val muteEmail: Boolean?)
