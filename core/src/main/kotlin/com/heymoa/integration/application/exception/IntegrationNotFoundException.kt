package com.heymoa.integration.application.exception

import com.heymoa.shared.domain.BaseException

class IntegrationNotFoundException(message: String? = null, cause: Throwable? = null) : BaseException(message, cause)
