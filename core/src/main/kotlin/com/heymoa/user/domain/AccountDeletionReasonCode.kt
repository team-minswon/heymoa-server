package com.heymoa.user.domain

enum class AccountDeletionReasonCode {
    MISSING_FEATURE,
    SECURITY_CONCERN,
    TRANSCRIPTION_QUALITY,
    OTHER_SERVICE,
    RARELY_USED,
    OTHER,
    ;

    companion object {
        const val MAX_DETAIL_LENGTH = 500
    }
}
