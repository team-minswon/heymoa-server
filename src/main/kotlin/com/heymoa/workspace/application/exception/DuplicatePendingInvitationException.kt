package com.heymoa.workspace.application.exception

import com.heymoa.common.domain.BaseException

class DuplicatePendingInvitationException(message: String? = null, cause: Throwable? = null) :
    BaseException(message, cause)
