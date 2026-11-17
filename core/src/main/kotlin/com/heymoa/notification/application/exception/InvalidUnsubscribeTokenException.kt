package com.heymoa.notification.application.exception

import com.heymoa.shared.domain.BaseException

class InvalidUnsubscribeTokenException(val reason: Reason) : BaseException("수신거부 토큰 거절: $reason") {
    enum class Reason {
        MALFORMED,

        UNKNOWN_KEY,

        BAD_SIGNATURE,

        WRONG_PURPOSE,

        UNKNOWN_KIND,

        REVOKED,
    }
}
