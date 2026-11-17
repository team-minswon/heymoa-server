package com.heymoa.outbox.application.exception

import com.heymoa.shared.domain.BaseException

class UnknownEventTypeException(message: String? = null, cause: Throwable? = null) : BaseException(message, cause)
