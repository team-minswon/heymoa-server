package com.heymoa.auth.domain

import com.heymoa.shared.domain.Language
import java.time.Instant

/**
 * 데스크톱 로그인·도구 연결의 브라우저 왕복 한 건이다. 순수 도메인 모델이다 — JPA 를 모른다. 매핑은 영속 모듈의
 * `DesktopAuthFlowEntity` 가 한다(APP-959).
 *
 * 단계([phase]) 전이는 아래 메서드가 하고, **저장은 호출하는 쪽이 `save` 로 명시한다** — 모델은 영속 컨텍스트에 붙어 있지 않아
 * 변경 감지로 반영되지 않는다. [id] 와 감사 시각은 저장 전에는 null 이다.
 */
class DesktopAuthFlow private constructor(
    val id: String?,
    val ticketHash: String,
    val state: String,
    val codeChallenge: String?,
    val workspaceId: String?,
    val provider: String?,
    /** 앱이 로그인을 시작할 때 보낸 화면 언어. 구버전 앱은 보내지 않는다(PRO-65) */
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

        /** 저장된 행에서 되살린다. 영속 모듈의 매핑만 부른다. */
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
