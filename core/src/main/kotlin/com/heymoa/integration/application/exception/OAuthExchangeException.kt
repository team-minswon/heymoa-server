package com.heymoa.integration.application.exception

import com.heymoa.shared.domain.BaseException

class OAuthExchangeException(message: String? = null, cause: Throwable? = null) : BaseException(message, cause) {
    override val logsStackTrace: Boolean get() = true
}
