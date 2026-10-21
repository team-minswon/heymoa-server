package com.heymoa.user.application

import com.heymoa.shared.infra.ConsentProperties
import com.heymoa.user.domain.ConsentDocumentType
import com.heymoa.user.domain.ConsentVersion
import java.time.Instant

interface UserConsentRepository {
    /**
     * 같은 사용자·문서·버전이 이미 있으면 아무것도 안 하고 0 을 돌려준다(처음 동의한 시각이 남는다). 동시에 두 번 와도
     * 예외 없이 한 행이다. 사용자가 없으면 0 이다.
     */
    fun insertIfAbsent(userId: String, consent: ConsentVersion, agreedAt: Instant): Int

    fun findAgreed(userId: String): Set<ConsentVersion>
}

fun ConsentProperties.currentVersions(): List<ConsentVersion> = listOf(
    ConsentVersion(ConsentDocumentType.PRIVACY, privacyVersion),
    ConsentVersion(ConsentDocumentType.TERMS, termsVersion),
)
