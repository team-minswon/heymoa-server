package com.heymoa.auth.application.exception

import com.heymoa.shared.domain.BaseException
import com.heymoa.shared.domain.RetryLater

class DesktopLoginRateLimitedException(override val retryAfterSeconds: Int) :
    BaseException("데스크톱 로그인 시작 한도를 초과했습니다."),
    RetryLater
