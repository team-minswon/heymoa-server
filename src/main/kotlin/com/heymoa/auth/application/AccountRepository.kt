package com.heymoa.auth.application

import com.heymoa.auth.domain.Account
import com.heymoa.auth.domain.AccountProvider

interface AccountRepository {
    fun save(account: Account): Account
    fun findByProviderIdAndAccountId(provider: AccountProvider, accountId: String): Account?
    fun existsByProviderIdAndAccountId(provider: AccountProvider, accountId: String): Boolean
}
