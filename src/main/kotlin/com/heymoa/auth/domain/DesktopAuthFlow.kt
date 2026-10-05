package com.heymoa.auth.domain

import com.heymoa.common.infra.persistence.AuditableEntity
import io.hypersistence.utils.hibernate.id.Tsid
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.Id
import jakarta.persistence.Table
import java.time.Instant

@Entity
@Table(name = "desktop_auth_flows")
class DesktopAuthFlow(
    @Column(nullable = false, unique = true, length = 64) val ticketHash: String,
    @Column(nullable = false, length = 128) val state: String,
    @Column(length = 43) val codeChallenge: String?,
    @Column(length = 13) val workspaceId: String? = null,
    @Column(length = 32) val provider: String? = null,
    userId: String? = null,
    @Column(nullable = false) val expiresAt: Instant,
) : AuditableEntity() {
    @Id @Tsid
    @Column(length = 13, nullable = false, updatable = false)
    val id: String? = null

    @Column(nullable = false, length = 32)
    var phase: String = "STARTED"
        protected set

    @Column(length = 13)
    var userId: String? = userId
        protected set

    @Column(unique = true, length = 64)
    var codeHash: String? = null
        protected set

    @Column(unique = true, length = 64)
    var providerStateHash: String? = null
        protected set
    fun launch() {
        phase = "LAUNCHED"
    }
    fun authenticate(userId: String, codeHash: String?) {
        this.userId = userId
        this.codeHash = codeHash
        phase = "AUTHENTICATED"
    }
    fun awaitProvider(stateHash: String) {
        providerStateHash = stateHash
        phase = "PROVIDER_PENDING"
    }
    fun consume() {
        phase = "CONSUMED"
    }
}
