package com.heymoa.user.application

import com.heymoa.user.domain.AccountDeletionReasonCode
import java.time.LocalDate

interface AccountDeletionReasonRepository {
    fun record(code: AccountDeletionReasonCode?, detail: String?, deletedOn: LocalDate, daysSinceSignup: Int)
}
