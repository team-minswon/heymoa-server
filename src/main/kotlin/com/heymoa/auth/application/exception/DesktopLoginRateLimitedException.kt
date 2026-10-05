package com.heymoa.auth.application.exception

import com.heymoa.common.domain.BaseException
import com.heymoa.common.domain.RetryLater

class DesktopLoginRateLimitedException(override val retryAfterSeconds: Int) :
    BaseException("데스크톱 로그인 시작 한도를 초과했습니다."),
    RetryLater
