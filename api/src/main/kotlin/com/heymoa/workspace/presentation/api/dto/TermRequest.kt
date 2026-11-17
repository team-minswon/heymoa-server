package com.heymoa.workspace.presentation.api.dto

import com.heymoa.common.presentation.api.validation.NormalizedNotBlank
import com.heymoa.common.presentation.api.validation.TrimmedSize
import com.heymoa.shared.domain.TermText

data class TermRequest(
    @field:NormalizedNotBlank
    @field:TrimmedSize(max = TermText.MAX_LENGTH)
    val term: String,
)
