package com.realillust.common.domain

abstract class BaseException(
    message: String? = null,
    cause: Throwable? = null
) : RuntimeException(message, cause)
