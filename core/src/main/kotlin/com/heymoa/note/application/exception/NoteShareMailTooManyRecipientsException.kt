package com.heymoa.note.application.exception

import com.heymoa.shared.domain.BaseException

class NoteShareMailTooManyRecipientsException(message: String? = null, cause: Throwable? = null) :
    BaseException(message, cause)
