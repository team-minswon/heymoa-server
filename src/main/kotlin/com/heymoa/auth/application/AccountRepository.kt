package com.heymoa.auth.application

import com.heymoa.auth.domain.Account

interface AccountRepository {
    fun save(account: Account): Account

    fun findByProviderIdAndAccountId(providerId: String, accountId: String): Account?
}
