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
    /** 지금 버전에만 동의를 남긴다. 하나라도 옛 버전이면 아무것도 남기지 않는다. 같은 버전을 다시 보내면 그대로다. */
    @Transactional
    operator fun invoke(userId: String, consents: Collection<ConsentVersion>) {
        val current = consentProperties.currentVersions()
        if (!current.containsAll(consents)) throw ConsentVersionOutdatedException()
        val now = clock.instant()
        consents.toSet().forEach { userConsentRepository.insertIfAbsent(userId, it, now) }
    }
}
