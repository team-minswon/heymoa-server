package com.heymoa.auth.application.exception

import com.heymoa.shared.domain.BaseException

class DeletedUserException(message: String? = null, cause: Throwable? = null) : BaseException(message, cause)
