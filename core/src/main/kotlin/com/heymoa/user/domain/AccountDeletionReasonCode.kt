package com.heymoa.user.domain

/** 탈퇴 사유(PRO-69, APP-1381). 하나만 고르고 고르지 않아도 된다. 통계로만 남고 사용자와 연결하지 않는다. */
enum class AccountDeletionReasonCode {
    MISSING_FEATURE,
    SECURITY_CONCERN,
    TRANSCRIPTION_QUALITY,
    OTHER_SERVICE,
    RARELY_USED,
    OTHER,
    ;

    companion object {
        /** 기타 자유 입력 상한. DB 열과 요청 검증이 같은 값을 쓴다. */
        const val MAX_DETAIL_LENGTH = 500
    }
}
