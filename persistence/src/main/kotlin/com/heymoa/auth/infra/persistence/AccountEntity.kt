package com.heymoa.auth.infra.persistence

import com.heymoa.auth.domain.Account
import com.heymoa.auth.domain.AccountProvider
import com.heymoa.common.infra.persistence.AuditableJpaEntity
import io.hypersistence.utils.hibernate.id.Tsid
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.EnumType
import jakarta.persistence.Enumerated
import jakarta.persistence.Id
import jakarta.persistence.Table
import jakarta.persistence.UniqueConstraint

/** 외부 로그인 계정의 JPA 매핑이다. 만든 뒤 바뀌는 열이 없다. */
@Entity
@Table(
    name = "accounts",
    uniqueConstraints = [
        UniqueConstraint(
            name = "uk_accounts_provider_account_id",
            columnNames = ["provider", "account_id"],
        ),
    ],
)
class AccountEntity private constructor(
    @Column(nullable = false)
    val userId: String,
    @Column(nullable = false)
    @Enumerated(EnumType.STRING)
    val provider: AccountProvider,
    @Column(nullable = false)
    val accountId: String,
) : AuditableJpaEntity() {
    @Id
    @Tsid
    @Column(length = 13, nullable = false, updatable = false)
    val id: String? = null

    fun toDomain(): Account = Account.restore(
        id = requireNotNull(id) { "저장되지 않은 계정 엔티티는 도메인 모델로 옮길 수 없습니다" },
        userId = userId,
        provider = provider,
        accountId = accountId,
        createdAt = createdAt,
        updatedAt = updatedAt,
    )

    companion object {
        fun from(account: Account): AccountEntity = AccountEntity(account.userId, account.provider, account.accountId)
    }
}
