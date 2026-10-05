package com.heymoa.auth.application.exception

import com.heymoa.common.domain.BaseException

enum class RefreshTokenFailureReason { MISSING_TOKEN, SESSION_NOT_FOUND, REVOKED, EXPIRED, UNKNOWN }

class InvalidRefreshTokenException(
    message: String? = null,
    cause: Throwable? = null,
    val reason: RefreshTokenFailureReason = RefreshTokenFailureReason.UNKNOWN,
) : BaseException(message, cause)
