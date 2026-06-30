package com.realillust.analysis.application.exception

import com.realillust.common.domain.BaseException

class IdempotencyConflictException(message: String = "Idempotency key conflict") : BaseException(message)
