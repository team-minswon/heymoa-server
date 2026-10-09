package com.heymoa.auth.application

import com.heymoa.auth.application.dto.OAuth2LoginCommand
import com.heymoa.auth.domain.Account
import com.heymoa.auth.domain.AccountProvider
import com.heymoa.shared.application.afterCommit
import com.heymoa.user.application.UserMetrics
import com.heymoa.user.application.UserRepository
import com.heymoa.user.application.exception.UserNotFoundException
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Transactional

@Component
class ResolveOAuthUserHandler(
    private val userRepository: UserRepository,
    private val accountRepository: AccountRepository,
    private val provisionGoogleUserHandler: ProvisionGoogleUserHandler,
    private val userMetrics: UserMetrics,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    init {
        userMetrics.prime(AccountProvider.entries.map { it.name.lowercase() })
    }

    @Transactional
    fun resolve(command: OAuth2LoginCommand): String {
        val account = accountRepository.findByProviderIdAndAccountId(command.provider, command.providerAccountId)
        val user = if (account == null) {
            provisionGoogleUserHandler(command).also { newUser ->
                accountRepository.save(
                    Account.create(requireNotNull(newUser.id), command.provider, command.providerAccountId),
                )
                // 같은 계정의 동시 첫 로그인은 한쪽이 유니크 위반으로 롤백된다 — 커밋된 쪽만 센다
                afterCommit { userMetrics.signedUp(command.provider.name.lowercase()) }
            }
        } else {
            userRepository.findById(account.userId) ?: throw UserNotFoundException()
        }
        val userId = requireNotNull(user.id)
        log.info("OAuth2 사용자 확인 완료: userId={}, isNewUser={}", userId, account == null)
        return userId
    }
}
