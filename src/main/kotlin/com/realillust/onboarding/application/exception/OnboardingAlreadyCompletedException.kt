package com.realillust.onboarding.application.exception

import com.realillust.common.domain.BaseException

class OnboardingAlreadyCompletedException(message: String = "이미 온보딩을 완료한 사용자입니다.", cause: Throwable? = null) :
    BaseException(message, cause)
