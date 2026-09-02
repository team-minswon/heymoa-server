package com.heymoa.contextclassification.application.exception

import com.heymoa.common.domain.BaseException
import com.heymoa.contextclassification.application.ContextApplyRejectReason

class ContextApplyInvalidException(val reason: String) : BaseException(reason) {
    constructor(reason: ContextApplyRejectReason) : this(reason.name)
}
