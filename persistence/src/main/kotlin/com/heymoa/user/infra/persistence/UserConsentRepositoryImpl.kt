package com.heymoa.user.infra.persistence

import com.heymoa.user.application.UserConsentRepository
import com.heymoa.user.domain.ConsentVersion
import io.hypersistence.tsid.TSID
import org.springframework.stereotype.Repository
import java.time.Instant

@Repository
class UserConsentRepositoryImpl(private val jpaRepository: UserConsentJpaRepository) : UserConsentRepository {
    /** 네이티브 INSERT 라 `@Tsid` 생성기를 안 거칩니다. 같은 TSID 를 여기서 만듭니다. */
    override fun insertIfAbsent(userId: String, consent: ConsentVersion, agreedAt: Instant): Int =
        jpaRepository.insertIfAbsent(
            id = TSID.Factory.getTsid().toString(),
            userId = userId,
            documentType = consent.documentType.name,
            documentVersion = consent.version,
            agreedAt = agreedAt,
        )

    override fun findAgreed(userId: String): Set<ConsentVersion> = jpaRepository.findByUserId(userId)
        .mapTo(mutableSetOf()) { ConsentVersion(requireNotNull(it.documentType), requireNotNull(it.documentVersion)) }
}
