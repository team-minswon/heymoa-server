package com.heymoa.user.application.dto

import com.heymoa.user.domain.ConsentStatus

data class CurrentUserResult(val user: CurrentUserInfoProjection, val consents: List<ConsentStatus>)
