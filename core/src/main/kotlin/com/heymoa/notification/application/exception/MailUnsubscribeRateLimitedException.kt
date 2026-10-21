package com.heymoa.notification.application.exception

import com.heymoa.shared.domain.BaseException

class MailUnsubscribeRateLimitedException(message: String? = null, cause: Throwable? = null) :
    BaseException(message, cause)
