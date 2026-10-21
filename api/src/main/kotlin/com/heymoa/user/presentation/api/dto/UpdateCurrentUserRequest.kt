package com.heymoa.user.presentation.api.dto

import com.heymoa.shared.domain.Language
import jakarta.validation.constraints.NotNull
import jakarta.validation.constraints.Pattern

/** `PATCH /v1/users/me`. 지금 바꿀 수 있는 것은 화면 언어 하나다(PRO-65). */
data class UpdateCurrentUserRequest(@field:NotNull @field:Pattern(regexp = Language.PATTERN) val language: String?) {
    fun toLanguage(): Language = Language.of(requireNotNull(language))
}
