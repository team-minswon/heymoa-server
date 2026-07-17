package com.heymoa.auth.domain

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
@Table(name = "signup_tickets")
class SignupTicket private constructor(
    provider: AccountProvider,
    providerAccountId: String,
    email: String,
    name: String,
    image: String?,
    invitationId: String?,
    tokenDigest: String,
    now: Instant,
    ttl: Duration,
) : AuditableEntity() {
    @Id
    @Tsid
    @Column(length = 13, nullable = false, updatable = false)
    val id: String? = null

    @Enumerated(EnumType.STRING)
    @Column(length = 20, nullable = false, updatable = false)
    var provider: AccountProvider = provider
        protected set

    @Column(length = MAX_PROVIDER_ACCOUNT_ID_LENGTH, nullable = false, updatable = false)
    var providerAccountId: String = validateProviderAccountId(providerAccountId)
        protected set

    @Column(length = MAX_EMAIL_LENGTH, nullable = false)
    var email: String = normalizeEmail(email)
        protected set

    @Column(length = MAX_NAME_LENGTH, nullable = false)
    var name: String = normalizeName(name)
        protected set

    @Column(length = MAX_IMAGE_LENGTH)
    var image: String? = validateImage(image)
        protected set

    @Column(length = 13)
    var invitationId: String? = validateInvitationId(invitationId)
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
    var consumedAt: Instant? = null
        protected set

    fun stateAt(now: Instant): SignupTicketState = when {
        consumedAt != null -> SignupTicketState.CONSUMED
        !now.isBefore(expiresAt) -> SignupTicketState.EXPIRED
        else -> SignupTicketState.USABLE
    }

    fun consume(now: Instant) {
        check(stateAt(now) == SignupTicketState.USABLE) { "사용 가능한 가입 티켓만 소비할 수 있습니다." }
        consumedAt = now
    }

    fun rotate(
        email: String,
        name: String,
        image: String?,
        invitationId: String?,
        newTokenDigest: String,
        now: Instant,
        ttl: Duration,
    ) {
        this.email = normalizeEmail(email)
        this.name = normalizeName(name)
        this.image = validateImage(image)
        this.invitationId = validateInvitationId(invitationId)
        tokenDigest = validateTokenDigest(newTokenDigest)
        tokenVersion += 1
        expiresAt = calculateExpiry(now, ttl)
        consumedAt = null
    }

    companion object {
        private const val MAX_PROVIDER_ACCOUNT_ID_LENGTH = 255
        private const val MAX_EMAIL_LENGTH = 320
        private const val MAX_NAME_LENGTH = 100
        private const val MAX_IMAGE_LENGTH = 2048
        private const val TOKEN_DIGEST_LENGTH = 64

        fun create(
            provider: AccountProvider,
            providerAccountId: String,
            email: String,
            name: String,
            image: String?,
            invitationId: String?,
            tokenDigest: String,
            now: Instant,
            ttl: Duration,
        ): SignupTicket = SignupTicket(
            provider = provider,
            providerAccountId = providerAccountId,
            email = email,
            name = name,
            image = image,
            invitationId = invitationId,
            tokenDigest = tokenDigest,
            now = now,
            ttl = ttl,
        )

        private fun validateProviderAccountId(value: String): String = value.also {
            require(it.isNotBlank() && it.length <= MAX_PROVIDER_ACCOUNT_ID_LENGTH) {
                "OAuth 공급자 계정 ID가 올바르지 않습니다."
            }
        }

        private fun normalizeEmail(value: String): String = EmailNormalizer.normalize(value).also {
            require(it.isNotEmpty() && it.length <= MAX_EMAIL_LENGTH) { "가입 이메일이 올바르지 않습니다." }
        }

        private fun normalizeName(value: String): String = value.trim().also {
            require(it.isNotEmpty() && it.length <= MAX_NAME_LENGTH) { "가입 이름은 1~100자여야 합니다." }
        }

        private fun validateImage(value: String?): String? = value?.also {
            require(it.length <= MAX_IMAGE_LENGTH) { "프로필 이미지 URL은 2,048자 이하여야 합니다." }
        }

        private fun validateInvitationId(value: String?): String? = value?.also {
            require(it.length == 13) { "초대 ID는 13자리여야 합니다." }
        }

        private fun validateTokenDigest(value: String): String = value.also {
            require(it.length == TOKEN_DIGEST_LENGTH) { "가입 티켓 digest 길이가 올바르지 않습니다." }
        }

        private fun calculateExpiry(now: Instant, ttl: Duration): Instant {
            require(!ttl.isNegative && !ttl.isZero) { "가입 티켓 만료 시간은 0보다 커야 합니다." }
            return now.plus(ttl)
        }
    }
}
