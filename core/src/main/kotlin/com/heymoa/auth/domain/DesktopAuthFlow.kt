package com.heymoa.auth.domain

import com.heymoa.shared.domain.Language
import java.time.Instant

class DesktopAuthFlow private constructor(
    val id: String?,
    val ticketHash: String,
    val state: String,
    val codeChallenge: String?,
    val workspaceId: String?,
    val provider: String?,
    val language: Language?,
    userId: String?,
    val expiresAt: Instant,
    phase: String,
    codeHash: String?,
    providerStateHash: String?,
    val createdAt: Instant?,
    val updatedAt: Instant?,
) {
    var phase: String = phase
        private set

    var userId: String? = userId
        private set

    var codeHash: String? = codeHash
        private set

    var providerStateHash: String? = providerStateHash
        private set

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

    companion object {
        fun create(
            ticketHash: String,
            state: String,
            codeChallenge: String?,
            workspaceId: String? = null,
            provider: String? = null,
            userId: String? = null,
            expiresAt: Instant,
            language: Language? = null,
        ): DesktopAuthFlow = DesktopAuthFlow(
            id = null,
            ticketHash = ticketHash,
            state = state,
            codeChallenge = codeChallenge,
            workspaceId = workspaceId,
            provider = provider,
            language = language,
            userId = userId,
            expiresAt = expiresAt,
            phase = "STARTED",
            codeHash = null,
            providerStateHash = null,
            createdAt = null,
            updatedAt = null,
        )

        fun restore(
            id: String,
            ticketHash: String,
            state: String,
            codeChallenge: String?,
            workspaceId: String?,
            provider: String?,
            language: Language?,
            userId: String?,
            expiresAt: Instant,
            phase: String,
            codeHash: String?,
            providerStateHash: String?,
            createdAt: Instant,
            updatedAt: Instant,
        ): DesktopAuthFlow = DesktopAuthFlow(
            id, ticketHash, state, codeChallenge, workspaceId, provider, language, userId, expiresAt,
            phase, codeHash, providerStateHash, createdAt, updatedAt,
        )
    }
}
