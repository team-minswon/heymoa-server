package com.heymoa.user.application

import com.heymoa.shared.infra.ConsentProperties
import com.heymoa.user.application.dto.CurrentUserResult
import com.heymoa.user.application.exception.UserNotFoundException
import com.heymoa.user.domain.ConsentStatus
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

@Service
class GetCurrentUserInfoService(
    private val userDao: UserDao,
    private val userConsentRepository: UserConsentRepository,
    private val consentProperties: ConsentProperties,
) {

    @Transactional(readOnly = true)
    operator fun invoke(userId: String): CurrentUserResult {
        val user = userDao.findCurrentUserInfo(userId) ?: throw UserNotFoundException()
        val agreed = userConsentRepository.findAgreed(userId)
        val consents = consentProperties.currentVersions().map {
            ConsentStatus(it.documentType, it.version, it in agreed)
        }
        return CurrentUserResult(user, consents)
    }
}
