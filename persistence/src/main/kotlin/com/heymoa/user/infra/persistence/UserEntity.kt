package com.heymoa.user.infra.persistence

import com.heymoa.common.infra.persistence.AuditableJpaEntity
import com.heymoa.shared.domain.Language
import com.heymoa.user.domain.User
import io.hypersistence.utils.hibernate.id.Tsid
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.Id
import jakarta.persistence.Table
import java.time.Instant

@Entity
@Table(name = "users")
class UserEntity private constructor(
    @Column(nullable = false, columnDefinition = "TEXT")
    val name: String,
    @Column(nullable = false, unique = true, length = 320)
    val email: String,
) : AuditableJpaEntity() {
    @Id
    @Tsid
    @Column(length = 13, nullable = false, updatable = false)
    val id: String? = null

    @Column(columnDefinition = "TEXT")
    var image: String? = null
        protected set

    /** 쓰기는 [UserJpaRepository.changeLanguage] 한 문장이라, 먼저 읽힌 엔티티가 저장될 때 덮지 않게 INSERT·UPDATE 에서 뺍니다. */
    @Column(length = 2, insertable = false, updatable = false)
    val language: String? = null

    @Column(insertable = false, updatable = false)
    val deletedAt: Instant? = null

    fun reflect(user: User) {
        image = user.image
    }

    fun toDomain(): User = User.restore(
        id = requireNotNull(id) { "저장되지 않은 사용자 엔티티는 도메인 모델로 옮길 수 없습니다" },
        name = name,
        email = email,
        image = image,
        createdAt = createdAt,
        updatedAt = updatedAt,
        deletedAt = deletedAt,
        language = language?.let(Language::of),
    )

    companion object {
        fun from(user: User): UserEntity = UserEntity(user.name, user.email).also { it.reflect(user) }
    }
}
