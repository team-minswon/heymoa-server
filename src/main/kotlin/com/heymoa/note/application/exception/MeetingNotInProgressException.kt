package com.heymoa.note.application.exception

import com.heymoa.common.domain.BaseException

class MeetingNotInProgressException(message: String? = null, cause: Throwable? = null) : BaseException(message, cause)
