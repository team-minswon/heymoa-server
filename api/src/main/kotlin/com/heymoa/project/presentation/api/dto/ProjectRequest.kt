package com.heymoa.project.presentation.api.dto

import com.heymoa.common.presentation.api.validation.NormalizedNotBlank
import com.heymoa.common.presentation.api.validation.TrimmedSize
import com.heymoa.project.domain.Project

data class ProjectRequest(
    @field:NormalizedNotBlank
    @field:TrimmedSize(max = Project.MAX_NAME_LENGTH)
    val name: String,
    @field:TrimmedSize(max = Project.MAX_DESCRIPTION_LENGTH)
    val description: String?,
)
