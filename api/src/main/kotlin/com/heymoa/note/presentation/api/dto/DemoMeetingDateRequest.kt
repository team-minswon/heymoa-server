package com.heymoa.note.presentation.api.dto

import com.heymoa.common.presentation.api.validation.DbInstant
import jakarta.validation.constraints.Size
import java.time.Instant

data class DemoMeetingDateRequest(
    @field:Size(min = 13, max = 13) val userId: String,
    @field:Size(min = 13, max = 13) val workspaceId: String,
    @field:DbInstant val startedAt: Instant,
)
