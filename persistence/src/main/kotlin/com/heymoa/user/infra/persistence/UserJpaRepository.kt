package com.heymoa.user.infra.persistence

import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Modifying
import org.springframework.data.jpa.repository.Query
import java.time.Instant

interface UserJpaRepository : JpaRepository<UserEntity, String> {
    // users.email은 OAuth 값 그대로 저장되어 대소문자가 섞일 수 있다 — 조회 쪽에서 소문자로 맞춘다.
    // `IgnoreCase` 는 `upper()` 를 내서 `uk_users_email_lower`(V21) 를 못 탄다. 호출자가 소문자를 준다
    @Query("select u from UserEntity u where lower(u.email) = :email")
    fun findByEmailLower(email: String): UserEntity?

    // first_recording_at 은 엔티티에 매핑하지 않는다 — 이 문장 말고는 쓰지 않는 열이라 save 가 덮을 일이 없다(APP-1249).
    // 영속성 컨텍스트를 비우지 않는다: 호출자 트랜잭션이 들고 있는 노트·세션을 잃는다
    @Modifying
    @Query(
        value = "update users set first_recording_at = :at where id = :userId and first_recording_at is null",
        nativeQuery = true,
    )
    fun markFirstRecording(userId: String, at: Instant): Int

    // language 도 엔티티 저장으로는 안 쓴다(UserEntity.language). 같은 값을 다시 써도 결과가 같다
    @Modifying
    @Query(value = "update users set language = :language where id = :userId", nativeQuery = true)
    fun changeLanguage(userId: String, language: String): Int

    fun existsByIdAndDeletedAtIsNull(id: String): Boolean

    // 자리표시 주소는 사용자 id 로 유일하고 `.invalid` 라 어디로도 배달되지 않는다(RFC 2606). 엔티티를 거치지 않아 같은 트랜잭션에서
    // 먼저 읽힌 엔티티가 저장돼도 email 을 덮지 않는다(email 은 처음 저장 때만 쓰인다)
    @Modifying
    @Query(
        value = "update users set deleted_at = :now, email = 'deleted+' || id || '@deleted.heymoa.invalid', " +
            "image = null, updated_at = :now where id = :id and deleted_at is null",
        nativeQuery = true,
    )
    fun markDeleted(id: String, now: Instant): Int
}
