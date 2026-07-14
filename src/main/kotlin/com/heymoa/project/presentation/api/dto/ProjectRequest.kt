package com.heymoa.project.presentation.api.dto

import com.heymoa.project.domain.Project
import jakarta.validation.constraints.NotBlank
import jakarta.validation.constraints.Size

data class ProjectRequest(
    @field:NotBlank
    @field:Size(max = Project.MAX_NAME_LENGTH)
    val name: String,
    @field:Size(max = Project.MAX_DESCRIPTION_LENGTH)
    val description: String?,
)
