package com.heymoa.user.infra.persistence

import com.heymoa.user.domain.ConsentDocumentType
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Modifying
import org.springframework.data.jpa.repository.Query
import java.time.Instant

interface UserConsentJpaRepository : JpaRepository<UserConsentEntity, String> {
    /**
     * 없을 때만 넣는다. JPQL 에 `ON CONFLICT` 가 없어 네이티브다 — 화면이 두 번 불러도(이중 클릭·재시도) 유니크 위반 대신 0행이다.
     * VALUES 가 아니라 `users` 에서 SELECT 해 지워진 사용자는 FK 예외 대신 0행이다.
     */
    @Modifying
    @Query(
        value = "insert into user_consents (id, user_id, document_type, document_version, agreed_at) " +
            "select :id, u.id, :documentType, :documentVersion, :agreedAt from users u where u.id = :userId " +
            "on conflict (user_id, document_type, document_version) do nothing",
        nativeQuery = true,
    )
    fun insertIfAbsent(
        id: String,
        userId: String,
        documentType: String,
        documentVersion: String,
        agreedAt: Instant,
    ): Int

    fun findByUserId(userId: String): List<UserConsentEntity>
}
