package com.heymoa.common.infra.persistence

import jakarta.persistence.Column
import jakarta.persistence.EntityListeners
import jakarta.persistence.MappedSuperclass
import org.springframework.data.annotation.CreatedDate
import org.springframework.data.annotation.LastModifiedDate
import org.springframework.data.jpa.domain.support.AuditingEntityListener
import java.time.Instant

/**
 * 도메인 모델과 분리된 JPA 엔티티의 감사 기반 클래스다(APP-949). 영속 모듈에만 있다.
 *
 * 유일한 감사 기반이다(공용 계층의 `AuditableEntity` 는 I46 에서 지웠다). 감사 시각은 엔티티에만 있고, 도메인 모델은 저장 뒤 `save` 반환값으로 받는다.
 */
@MappedSuperclass
@EntityListeners(AuditingEntityListener::class)
abstract class AuditableJpaEntity {
    @CreatedDate
    @Column(nullable = false, updatable = false)
    var createdAt: Instant = Instant.EPOCH
        protected set

    @LastModifiedDate
    @Column(nullable = false)
    var updatedAt: Instant = Instant.EPOCH
        protected set
}
