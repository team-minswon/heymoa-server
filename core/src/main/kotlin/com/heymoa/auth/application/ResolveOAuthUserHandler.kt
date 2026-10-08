package com.heymoa.auth.application

import com.heymoa.auth.application.dto.OAuth2LoginCommand
import com.heymoa.auth.domain.Account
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
) {
    private val log = LoggerFactory.getLogger(javaClass)

    @Transactional
    fun resolve(command: OAuth2LoginCommand): String {
        val account = accountRepository.findByProviderIdAndAccountId(command.provider, command.providerAccountId)
        val user = if (account == null) {
            provisionGoogleUserHandler(command).also { newUser ->
                accountRepository.save(
                    Account.create(requireNotNull(newUser.id), command.provider, command.providerAccountId),
                )
            }
        } else {
            userRepository.findById(account.userId) ?: throw UserNotFoundException()
        }
        val userId = requireNotNull(user.id)
        log.info("OAuth2 사용자 확인 완료: userId={}, isNewUser={}", userId, account == null)
        return userId
    }
}
