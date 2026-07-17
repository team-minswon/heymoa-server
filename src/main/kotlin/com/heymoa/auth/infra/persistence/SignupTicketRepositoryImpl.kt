package com.heymoa.auth.infra.persistence

import com.heymoa.auth.application.SignupTicketRepository
import com.heymoa.auth.domain.AccountProvider
import com.heymoa.auth.domain.SignupTicket
import org.springframework.stereotype.Repository

@Repository
class SignupTicketRepositoryImpl(private val jpaRepository: SignupTicketJpaRepository) : SignupTicketRepository {
    override fun save(ticket: SignupTicket): SignupTicket = jpaRepository.save(ticket)

    override fun findByTokenDigest(tokenDigest: String): SignupTicket? = jpaRepository.findByTokenDigest(tokenDigest)

    override fun findByTokenDigestForUpdate(tokenDigest: String): SignupTicket? =
        jpaRepository.findByTokenDigestForUpdate(tokenDigest)

    override fun findByProviderAndProviderAccountIdForUpdate(
        provider: AccountProvider,
        providerAccountId: String,
    ): SignupTicket? = jpaRepository.findByProviderAndProviderAccountIdForUpdate(provider, providerAccountId)
}
