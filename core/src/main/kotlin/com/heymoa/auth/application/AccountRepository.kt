package com.heymoa.auth.application

import com.heymoa.auth.domain.Account
import com.heymoa.auth.domain.AccountProvider

interface AccountRepository {
    fun save(account: Account): Account
    fun findByProviderIdAndAccountId(provider: AccountProvider, accountId: String): Account?

    /** 그 사용자의 로그인 수단을 모두 지운다(탈퇴, PRO-69). 같은 Google 계정으로 다시 오면 새 사용자다. */
    fun deleteByUserId(userId: String): Int
}
