package com.heymoa.user.application

import com.heymoa.user.domain.AccountDeletionReasonCode
import java.time.Instant

/** 탈퇴 사유 통계 한 줄(PRO-69, APP-1381). 사용자를 가리키는 값을 받지 않는다. */
interface AccountDeletionReasonRepository {
    fun record(code: AccountDeletionReasonCode?, detail: String?, deletedAt: Instant, daysSinceSignup: Int)
}
