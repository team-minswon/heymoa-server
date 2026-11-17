package com.heymoa.user.infra.persistence

import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Modifying
import org.springframework.data.jpa.repository.Query
import java.time.Instant

interface UserJpaRepository : JpaRepository<UserEntity, String> {
    // users.email은 OAuth 값 그대로라 대소문자가 섞입니다. `IgnoreCase` 는 `upper()` 를 내서 `uk_users_email_lower` 를
    // 못 타므로 호출자가 소문자를 줍니다
    @Query("select u from UserEntity u where lower(u.email) = :email")
    fun findByEmailLower(email: String): UserEntity?

    @Modifying
    @Query(
        value = "update users set first_recording_at = :at where id = :userId and first_recording_at is null",
        nativeQuery = true,
    )
    fun markFirstRecording(userId: String, at: Instant): Int

    @Modifying
    @Query(value = "update users set language = :language where id = :userId", nativeQuery = true)
    fun changeLanguage(userId: String, language: String): Int

    fun existsByIdAndDeletedAtIsNull(id: String): Boolean

    // 자리표시 주소는 `.invalid` 라 어디로도 배달되지 않습니다(RFC 2606)
    @Modifying
    @Query(
        value = "update users set deleted_at = :now, email = 'deleted+' || id || '@deleted.heymoa.invalid', " +
            "image = null, updated_at = :now where id = :id and deleted_at is null",
        nativeQuery = true,
    )
    fun markDeleted(id: String, now: Instant): Int
}
