package com.heymoa.user.infra.persistence

import com.heymoa.user.domain.ConsentDocumentType
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.EnumType
import jakarta.persistence.Enumerated
import jakarta.persistence.Id
import jakarta.persistence.Table
import java.time.Instant

/**
 * 동의 기록의 JPA 매핑이다. 읽기만 한다 — 넣는 것은 `ON CONFLICT DO NOTHING` 네이티브 INSERT
 * ([UserConsentJpaRepository.insertIfAbsent]) 하나이고 행은 바뀌지 않는다.
 */
@Entity
@Table(name = "user_consents")
class UserConsentEntity protected constructor() {
    @Id
    @Column(length = 13, nullable = false, updatable = false)
    val id: String? = null

    @Column(length = 13, nullable = false, updatable = false)
    val userId: String? = null

    @Enumerated(EnumType.STRING)
    @Column(length = 20, nullable = false, updatable = false)
    val documentType: ConsentDocumentType? = null

    @Column(length = 40, nullable = false, updatable = false)
    val documentVersion: String? = null

    @Column(nullable = false, updatable = false)
    val agreedAt: Instant? = null
}
