package com.realillust.idempotency.application.exception

import com.realillust.common.domain.BaseException

class IdempotencyConflictException(message: String = "멱등성 키 요청이 충돌했습니다.") : BaseException(message)
