package com.heymoa.idempotency.application.exception

import com.heymoa.common.domain.BaseException

class IdempotencyInProgressException(message: String = "동일한 멱등성 키 요청이 이미 처리 중입니다.") : BaseException(message)
