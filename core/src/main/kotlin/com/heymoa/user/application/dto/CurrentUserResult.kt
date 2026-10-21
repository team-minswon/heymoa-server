package com.heymoa.user.application.dto

import com.heymoa.user.domain.ConsentStatus

/** 내 정보. [consents] 는 필수 문서마다 지금 버전에 동의했는지다. */
data class CurrentUserResult(val user: CurrentUserInfoProjection, val consents: List<ConsentStatus>)
