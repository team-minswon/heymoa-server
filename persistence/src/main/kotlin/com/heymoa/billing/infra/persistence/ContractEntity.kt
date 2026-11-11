package com.heymoa.billing.infra.persistence

import com.heymoa.billing.domain.Contract
import com.heymoa.billing.domain.ContractStatus
import com.heymoa.billing.domain.ProviderScope
import com.heymoa.common.infra.persistence.AuditableJpaEntity
import com.heymoa.shared.domain.BillingMode
import com.heymoa.shared.domain.BillingProvider
import io.hypersistence.utils.hibernate.id.Tsid
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.EnumType
import jakarta.persistence.Enumerated
import jakarta.persistence.Id
import jakarta.persistence.Table
import java.time.Instant

/** PG 계약의 JPA 매핑이다. scope 열은 `updatable = false` 라 생성 뒤 바뀌지 않는다. */
@Entity
@Table(name = "billing_contracts")
class ContractEntity private constructor(
    @Column(length = 13, nullable = false, updatable = false)
    val subscriptionId: String,
    @Enumerated(EnumType.STRING)
    @Column(length = 20, nullable = false, updatable = false)
    val provider: BillingProvider,
    @Enumerated(EnumType.STRING)
    @Column(length = 10, nullable = false, updatable = false)
    val mode: BillingMode,
    @Column(length = 100, nullable = false, updatable = false)
    val merchantId: String,
) : AuditableJpaEntity() {
    @Id
    @Tsid
    @Column(length = 13, nullable = false, updatable = false)
    val id: String? = null

    @Enumerated(EnumType.STRING)
    @Column(length = 20, nullable = false)
    var status: ContractStatus = ContractStatus.ACTIVE
        protected set

    @Column
    var retiredAt: Instant? = null
        protected set

    fun reflect(model: Contract) {
        status = model.status
        retiredAt = model.retiredAt
    }

    fun toDomain(): Contract = Contract.restore(
        id = requireNotNull(id) { "저장되지 않은 계약 엔티티는 도메인 모델로 옮길 수 없습니다" },
        subscriptionId = subscriptionId,
        scope = ProviderScope(provider, mode, merchantId),
        status = status,
        retiredAt = retiredAt,
        createdAt = createdAt,
    )

    companion object {
        fun from(model: Contract): ContractEntity = ContractEntity(
            model.subscriptionId,
            model.scope.provider,
            model.scope.mode,
            model.scope.merchantId,
        ).apply { reflect(model) }
    }
}
