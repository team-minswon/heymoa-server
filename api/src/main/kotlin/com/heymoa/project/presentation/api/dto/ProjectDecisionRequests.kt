package com.heymoa.project.presentation.api.dto

import jakarta.validation.constraints.Min
import jakarta.validation.constraints.NotBlank
import jakarta.validation.constraints.NotNull

data class CreateProjectDecisionRequest(@field:NotBlank val content: String)

data class UpdateProjectDecisionRequest(
    @field:NotNull @field:Min(1) val revision: Long? = null,
    @field:NotBlank val content: String,
)

data class EndProjectDecisionRequest(
    @field:NotNull @field:Min(1) val revision: Long? = null,
    @field:NotBlank val reason: String,
)

data class SupersedeProjectDecisionRequest(
    @field:NotNull @field:Min(1) val revision: Long? = null,
    @field:NotBlank val content: String,
)
