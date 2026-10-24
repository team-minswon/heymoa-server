package com.heymoa.user.application

import com.heymoa.user.domain.AccountDeletionReasonCode
import java.time.LocalDate

/**
 * 탈퇴 사유 통계 한 줄(PRO-69, APP-1381). 사용자를 가리키는 값을 받지 않는다. 시각은 날짜(서비스 달력)로만 받는다 — 탈퇴 시각과
 * 맞대어 누구 사유인지 드러나지 않게(APP-1420).
 */
interface AccountDeletionReasonRepository {
    fun record(code: AccountDeletionReasonCode?, detail: String?, deletedOn: LocalDate, daysSinceSignup: Int)
}
