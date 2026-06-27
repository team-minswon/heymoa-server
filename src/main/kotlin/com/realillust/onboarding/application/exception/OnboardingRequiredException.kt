package com.realillust.onboarding.application.exception

import com.realillust.common.domain.BaseException

class OnboardingRequiredException(message: String = "온보딩 완료가 필요한 사용자입니다.", cause: Throwable? = null) :
    BaseException(message, cause)
