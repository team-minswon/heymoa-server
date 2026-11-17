package com.heymoa.shared.domain

abstract class BaseException(message: String? = null, cause: Throwable? = null) : RuntimeException(message, cause) {
    open val logsStackTrace: Boolean get() = false
}
