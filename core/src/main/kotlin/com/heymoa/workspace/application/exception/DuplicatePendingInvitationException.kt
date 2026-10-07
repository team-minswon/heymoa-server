package com.heymoa.workspace.application.exception

import com.heymoa.shared.domain.BaseException

class DuplicatePendingInvitationException(message: String? = null, cause: Throwable? = null) :
    BaseException(message, cause)
