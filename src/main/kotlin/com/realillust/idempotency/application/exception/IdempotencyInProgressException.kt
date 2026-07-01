package com.realillust.idempotency.application.exception

import com.realillust.common.domain.BaseException

class IdempotencyInProgressException(message: String = "동일한 멱등성 키 요청이 이미 처리 중입니다.") : BaseException(message)
