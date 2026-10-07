package com.heymoa.shared.application.exception

import com.heymoa.common.domain.BaseException

class ProjectNotFoundException(message: String? = null, cause: Throwable? = null) : BaseException(message, cause)
