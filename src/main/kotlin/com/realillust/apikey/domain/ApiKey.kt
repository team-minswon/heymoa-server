package com.realillust.apikey.domain

import com.realillust.common.infra.persistence.AuditableEntity
import com.realillust.apikey.application.exception.ApiKeyInvalidNameException
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.GeneratedValue
import jakarta.persistence.GenerationType
import jakarta.persistence.Id
import jakarta.persistence.Table
import java.time.Instant

@Entity
@Table(name = "api_keys")
class ApiKey(
    @Column(name = "key_id", nullable = false, unique = true, length = 64)
    val keyId: String,

    @Column(name = "organization_id", nullable = false)
    val organizationId: Long,

    @Column(nullable = false, length = 255)
    var name: String,

    @Column(name = "secret_key_hash", nullable = false, unique = true, length = 255)
    val secretKeyHash: String,

    @Column(name = "secret_suffix", nullable = false, length = 4)
    val secretSuffix: String,

    @Column(name = "created_by_user_id", nullable = false)
    val createdByUserId: Long,

    @Column(name = "revoked_at")
    var revokedAt: Instant? = null,

    @Column(name = "last_used_at")
    var lastUsedAt: Instant? = null,
) : AuditableEntity() {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    val id: Long = 0L

    val maskedKey: String get() = "sk_live_...$secretSuffix"

    val status: String get() = if (revokedAt == null) "ACTIVE" else "REVOKED"

    fun revoke(now: Instant = Instant.now()) {
        if (revokedAt == null) {
            revokedAt = now
        }
    }

    fun updateLastUsedAt(now: Instant = Instant.now()) {
        lastUsedAt = now
    }

    fun rename(newName: String?) {
        this.name = normalizeName(newName)
    }

    companion object {
        fun create(
            keyId: String,
            organizationId: Long,
            name: String?,
            secretKeyHash: String,
            secretSuffix: String,
            createdByUserId: Long
        ): ApiKey {
            return ApiKey(
                keyId = keyId,
                organizationId = organizationId,
                name = normalizeName(name),
                secretKeyHash = secretKeyHash,
                secretSuffix = secretSuffix,
                createdByUserId = createdByUserId
            )
        }

        private fun normalizeName(name: String?): String {
            val normalized = name?.trim().takeUnless { it.isNullOrBlank() } ?: "Untitled key"
            if (normalized.length > 255) {
                throw ApiKeyInvalidNameException()
            }
            return normalized
        }
    }
}
