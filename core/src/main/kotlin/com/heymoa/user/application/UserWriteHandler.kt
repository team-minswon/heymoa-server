package com.heymoa.user.application

import com.heymoa.shared.domain.Language
import com.heymoa.user.domain.AccountDeletionReasonCode
import com.heymoa.user.domain.User
import org.springframework.stereotype.Component
import java.time.Instant
import java.time.LocalDate

@Component
class UserWriteHandler(private val users: UserRepository, private val reasons: AccountDeletionReasonRepository) {
    fun save(user: User): User = users.save(user)

    fun changeLanguage(userId: String, language: Language): Boolean = users.changeLanguage(userId, language)

    fun markFirstRecording(userId: String, at: Instant): Boolean = users.markFirstRecording(userId, at)

    fun markDeleted(userId: String, now: Instant): Boolean = users.markDeleted(userId, now)

    fun recordDeletionReason(
        code: AccountDeletionReasonCode?,
        detail: String?,
        deletedOn: LocalDate,
        daysSinceSignup: Int,
    ) = reasons.record(code, detail, deletedOn, daysSinceSignup)
}
