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

/** 사용자의 JPA 매핑이다. 규칙은 도메인 모델 [User] 가 갖고, 여기는 열과 id 부여만 안다. */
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

    /**
     * 화면 언어(`ko`·`en`, PRO-65). 조회 투영만 읽는다. 쓰기는 [UserJpaRepository.changeLanguage] 한 문장이라, 같은 트랜잭션에서
     * 먼저 읽힌 엔티티가 저장될 때 덮지 않게 INSERT·UPDATE 에서 뺀다.
     */
    @Column(length = 2, insertable = false, updatable = false)
    val language: String? = null

    /** 탈퇴 시각(PRO-69). 쓰기는 [UserJpaRepository.markDeleted] 한 문장이라 엔티티 저장으로는 안 쓴다. */
    @Column(insertable = false, updatable = false)
    val deletedAt: Instant? = null

    /** 도메인 모델에서 바뀔 수 있는 값만 옮긴다. [name]·[email] 은 처음 저장할 때만 쓰인다. */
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
