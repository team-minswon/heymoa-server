package com.heymoa.integration.application.exception

import com.heymoa.shared.domain.BaseException

class OAuthRefreshRequiredException(message: String? = null, cause: Throwable? = null) : BaseException(message, cause)
