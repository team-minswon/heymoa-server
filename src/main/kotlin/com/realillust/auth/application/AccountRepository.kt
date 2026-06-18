package com.realillust.auth.application

import com.realillust.auth.domain.Account

interface AccountRepository {
    fun save(account: Account): Account

    fun findByProviderIdAndAccountId(
        providerId: String,
        accountId: String,
    ): Account?
}
