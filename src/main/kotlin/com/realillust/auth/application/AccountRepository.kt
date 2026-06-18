package com.realillust.auth.application

import com.realillust.auth.domain.Account
import com.realillust.auth.domain.AccountProvider

interface AccountRepository {
    fun save(account: Account): Account

    fun findByProviderAndProviderAccountId(
        provider: AccountProvider,
        providerAccountId: String,
    ): Account?
}
