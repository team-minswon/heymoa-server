package com.heymoa.auth.application

import com.heymoa.auth.application.dto.OAuth2LoginCommand
import com.heymoa.auth.application.dto.ResolvedOAuthUser
import com.heymoa.auth.domain.Account
import com.heymoa.auth.domain.AccountProvider
import com.heymoa.shared.application.ProductEvent
import com.heymoa.shared.application.ProductEventName
import com.heymoa.shared.application.ProductEvents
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
    private val productEvents: ProductEvents,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    init {
        userMetrics.prime(AccountProvider.entries.map { it.name.lowercase() })
    }

    @Transactional
    fun resolve(command: OAuth2LoginCommand): ResolvedOAuthUser {
        val account = accountRepository.findByProviderIdAndAccountId(command.provider, command.providerAccountId)
        val user = if (account == null) {
            provisionGoogleUserHandler(command).also { newUser ->
                accountRepository.save(
                    Account.create(requireNotNull(newUser.id), command.provider, command.providerAccountId),
                )
                val newUserId = requireNotNull(newUser.id)
                val provider = command.provider.name.lowercase()
                afterCommit {
                    userMetrics.signedUp(provider)
                    // 운영 알림(Grafana)이 이 줄을 읽습니다. 이메일·사진은 싣지 않습니다
                    log.info("신규 가입 완료: userId={}, userName={}, provider={}", newUserId, newUser.name, provider)
                }
                productEvents.record(
                    ProductEvent(
                        ProductEventName.USER_SIGNED_UP,
                        newUserId,
                        properties = mapOf("provider" to provider),
                    ),
                )
            }
        } else {
            userRepository.findById(account.userId) ?: throw UserNotFoundException()
        }
        val userId = requireNotNull(user.id)
        log.info("OAuth2 사용자 확인 완료: userId={}, isNewUser={}", userId, account == null)
        return ResolvedOAuthUser(userId, newUser = account == null)
    }
}
