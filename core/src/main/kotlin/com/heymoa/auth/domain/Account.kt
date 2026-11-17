package com.heymoa.auth.domain

import java.time.Instant

class Account private constructor(
    val id: String?,
    val userId: String,
    val provider: AccountProvider,
    val accountId: String,
    val createdAt: Instant?,
    val updatedAt: Instant?,
) {
    companion object {
        fun create(userId: String, provider: AccountProvider, accountId: String): Account =
            Account(null, userId, provider, accountId, null, null)

        fun restore(
            id: String,
            userId: String,
            provider: AccountProvider,
            accountId: String,
            createdAt: Instant,
            updatedAt: Instant,
        ): Account = Account(id, userId, provider, accountId, createdAt, updatedAt)
    }
}
