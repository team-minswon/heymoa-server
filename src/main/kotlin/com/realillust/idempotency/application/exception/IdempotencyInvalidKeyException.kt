package com.realillust.idempotency.application.exception

import com.realillust.common.domain.BaseException

class IdempotencyInvalidKeyException(message: String = "Idempotency key is invalid") : BaseException(message)
