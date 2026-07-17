package com.heymoa.invitation.domain

import com.heymoa.common.application.EmailNormalizer
import com.heymoa.common.infra.persistence.AuditableEntity
import io.hypersistence.utils.hibernate.id.Tsid
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.EnumType
import jakarta.persistence.Enumerated
import jakarta.persistence.Id
import jakarta.persistence.Table
import java.time.Duration
import java.time.Instant

@Entity
@Table(name = "workspace_invitations")
class WorkspaceInvitation private constructor(
    workspaceId: String,
    inviterUserId: String,
    inviteeEmail: String,
    role: WorkspaceInvitationRole,
    tokenDigest: String,
    now: Instant,
    ttl: Duration,
) : AuditableEntity() {
    @Id
    @Tsid
    @Column(length = 13, nullable = false, updatable = false)
    val id: String? = null

    @Column(length = 13, nullable = false, updatable = false)
    var workspaceId: String = workspaceId
        protected set

    @Column(length = 13, nullable = false, updatable = false)
    var inviterUserId: String = inviterUserId
        protected set

    @Column(length = MAX_EMAIL_LENGTH, nullable = false, updatable = false)
    var inviteeEmail: String = normalizeEmail(inviteeEmail)
        protected set

    @Enumerated(EnumType.STRING)
    @Column(length = 20, nullable = false, updatable = false)
    var role: WorkspaceInvitationRole = role
        protected set

    @Enumerated(EnumType.STRING)
    @Column(length = 20, nullable = false)
    var status: WorkspaceInvitationStatus = WorkspaceInvitationStatus.PENDING
        protected set

    @Column(length = TOKEN_DIGEST_LENGTH, nullable = false)
    var tokenDigest: String = validateTokenDigest(tokenDigest)
        protected set

    @Column(nullable = false)
    var tokenVersion: Int = 1
        protected set

    @Column(nullable = false)
    var expiresAt: Instant = calculateExpiry(now, ttl)
        protected set

    @Column
    var resolvedAt: Instant? = null
        protected set

    fun expireIfNeeded(now: Instant): Boolean {
        if (status != WorkspaceInvitationStatus.PENDING || now.isBefore(expiresAt)) {
            return false
        }
        resolve(WorkspaceInvitationStatus.EXPIRED, now)
        return true
    }

    fun accept(now: Instant) {
        transitionTo(WorkspaceInvitationStatus.ACCEPTED, now)
    }

    fun reject(now: Instant) {
        transitionTo(WorkspaceInvitationStatus.REJECTED, now)
    }

    fun cancel(now: Instant) {
        transitionTo(WorkspaceInvitationStatus.CANCELED, now)
    }

    fun rotateToken(newTokenDigest: String, now: Instant, ttl: Duration) {
        expireIfNeeded(now)
        requirePending()
        tokenDigest = validateTokenDigest(newTokenDigest)
        tokenVersion += 1
        expiresAt = calculateExpiry(now, ttl)
    }

    private fun transitionTo(target: WorkspaceInvitationStatus, now: Instant) {
        expireIfNeeded(now)
        requirePending()
        resolve(target, now)
    }

    private fun resolve(target: WorkspaceInvitationStatus, now: Instant) {
        status = target
        resolvedAt = now
    }

    private fun requirePending() {
        check(status == WorkspaceInvitationStatus.PENDING) { "PENDING 상태의 초대만 변경할 수 있습니다." }
    }

    companion object {
        private const val MAX_EMAIL_LENGTH = 320
        private const val TOKEN_DIGEST_LENGTH = 64

        fun create(
            workspaceId: String,
            inviterUserId: String,
            inviteeEmail: String,
            role: WorkspaceInvitationRole,
            tokenDigest: String,
            now: Instant,
            ttl: Duration,
        ): WorkspaceInvitation = WorkspaceInvitation(
            workspaceId = workspaceId,
            inviterUserId = inviterUserId,
            inviteeEmail = inviteeEmail,
            role = role,
            tokenDigest = tokenDigest,
            now = now,
            ttl = ttl,
        )

        private fun normalizeEmail(value: String): String = EmailNormalizer.normalize(value).also {
            require(it.isNotEmpty() && it.length <= MAX_EMAIL_LENGTH) { "초대 이메일 형식이 올바르지 않습니다." }
        }

        private fun validateTokenDigest(value: String): String = value.also {
            require(it.length == TOKEN_DIGEST_LENGTH) { "초대 토큰 digest 길이가 올바르지 않습니다." }
        }

        private fun calculateExpiry(now: Instant, ttl: Duration): Instant {
            require(!ttl.isNegative && !ttl.isZero) { "초대 만료 시간은 0보다 커야 합니다." }
            return now.plus(ttl)
        }
    }
}
