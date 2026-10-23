package com.heymoa.auth.application.exception

import com.heymoa.shared.domain.BaseException

/** 탈퇴 확인 문구가 「회원 탈퇴」와 다르다(PRO-69). 앞뒤 공백만 걷고 정확히 비교한다. */
class WithdrawalConfirmationMismatchException(message: String? = null, cause: Throwable? = null) :
    BaseException(message, cause)
