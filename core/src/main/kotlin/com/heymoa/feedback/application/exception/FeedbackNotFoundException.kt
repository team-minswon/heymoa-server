package com.heymoa.feedback.application.exception

import com.heymoa.shared.domain.BaseException

class FeedbackNotFoundException(message: String? = null, cause: Throwable? = null) : BaseException(message, cause)
