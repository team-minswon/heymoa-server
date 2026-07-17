package com.heymoa.auth.application

import com.heymoa.auth.domain.AccountProvider
import com.heymoa.auth.domain.SignupTicket

interface SignupTicketRepository {
    fun save(ticket: SignupTicket): SignupTicket

    fun findByTokenDigest(tokenDigest: String): SignupTicket?

    fun findByTokenDigestForUpdate(tokenDigest: String): SignupTicket?

    fun findByProviderAndProviderAccountIdForUpdate(
        provider: AccountProvider,
        providerAccountId: String,
    ): SignupTicket?
}
