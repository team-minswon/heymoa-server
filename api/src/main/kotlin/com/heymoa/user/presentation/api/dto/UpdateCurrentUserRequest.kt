package com.heymoa.user.presentation.api.dto

import com.heymoa.shared.domain.Language
import jakarta.validation.constraints.NotNull
import jakarta.validation.constraints.Pattern

data class UpdateCurrentUserRequest(@field:NotNull @field:Pattern(regexp = Language.PATTERN) val language: String?) {
    fun toLanguage(): Language = Language.of(requireNotNull(language))
}
