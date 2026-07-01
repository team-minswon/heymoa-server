package com.realillust.idempotency.application.exception

import com.realillust.common.domain.BaseException

class IdempotencyInvalidKeyException(message: String = "멱등성 키가 올바르지 않습니다.") : BaseException(message)
