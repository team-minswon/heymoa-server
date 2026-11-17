package com.heymoa.user.application

import com.heymoa.shared.infra.ConsentProperties
import com.heymoa.user.application.exception.ConsentVersionOutdatedException
import com.heymoa.user.domain.ConsentVersion
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock

@Service
class RecordConsentService(
    private val userConsentRepository: UserConsentRepository,
    private val consentProperties: ConsentProperties,
    private val clock: Clock,
) {
    @Transactional
    operator fun invoke(userId: String, consents: Collection<ConsentVersion>) {
        val current = consentProperties.currentVersions()
        if (!current.containsAll(consents)) throw ConsentVersionOutdatedException()
        val now = clock.instant()
        consents.toSet().forEach { userConsentRepository.insertIfAbsent(userId, it, now) }
    }
}
