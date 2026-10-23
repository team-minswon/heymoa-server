package com.heymoa.auth.infra.persistence

import com.heymoa.auth.application.AccountRepository
import com.heymoa.auth.domain.Account
import com.heymoa.auth.domain.AccountProvider
import org.springframework.stereotype.Repository

@Repository
class AccountRepositoryImpl(private val accountJpaRepository: AccountJpaRepository) : AccountRepository {
    /** 계정은 만든 뒤 바뀌는 값이 없다. id 가 있으면 이미 저장된 모델이라 그대로 돌려준다. */
    override fun save(account: Account): Account =
        if (account.id != null) account else accountJpaRepository.save(AccountEntity.from(account)).toDomain()

    override fun findByProviderIdAndAccountId(provider: AccountProvider, accountId: String): Account? =
        accountJpaRepository.findByProviderAndAccountId(provider, accountId)?.toDomain()

    override fun deleteByUserId(userId: String): Int = accountJpaRepository.deleteAllByUserId(userId)
}
