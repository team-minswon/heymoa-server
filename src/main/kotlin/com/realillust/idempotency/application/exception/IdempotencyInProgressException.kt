package com.realillust.idempotency.application.exception

import com.realillust.common.domain.BaseException

class IdempotencyInProgressException(message: String = "Idempotency request is already in progress") :
    BaseException(message)
