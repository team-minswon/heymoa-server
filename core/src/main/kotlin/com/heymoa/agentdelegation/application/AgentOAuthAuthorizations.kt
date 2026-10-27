package com.heymoa.agentdelegation.application

import java.time.Instant

/**
 * 외부 에이전트 OAuth 인가 기록(Spring Authorization Server 가 관리)을 application 이 SAS 를 모른 채 다루는 자리(APP-886).
 * 구현은 OAuth 가 켜졌을 때만 있다(`infra/oauth`).
 */
interface AgentOAuthAuthorizations {
    /** [userId] 가 시작해 동의를 기다리는 인가 요청. 없거나, 동의가 이미 끝났거나, 다른 사람의 것이면 null 이다. */
    fun findPendingConsent(state: String, userId: String): PendingAgentOAuthConsent?

    /**
     * [scopes] 를 허락한다. 요청한 범위의 부분집합이어야 한다 — 부르는 쪽이 고른다. SAS 동의 처리가 state·주체·클라이언트를 다시 검사하고 인가 코드를 만들어 기록에 저장한다. 그사이 요청이
     * 사라졌으면 [com.heymoa.agentdelegation.application.exception.AgentOAuthRequestNotFoundException] 이다.
     *
     * @return 인가 코드와 에이전트의 state 를 붙인 돌아갈 주소
     */
    fun approve(consent: PendingAgentOAuthConsent, userId: String, scopes: Set<String>): String

    /** 거절한다. SAS 가 인가 기록을 지우고, `error=access_denied` 를 붙인 돌아갈 주소를 돌려준다. */
    fun deny(consent: PendingAgentOAuthConsent, userId: String): String

    /**
     * access 토큰 원문이 가리키는 인가 기록 id 와 그 토큰의 범위. 토큰이 [now] 에 만료됐거나 무효로 표시됐으면(코드 재사용) null
     * 이다. 위임이 살았는지는 여기서 보지 않는다 — 부르는 쪽이 개인 토큰과 같은 위임 판정을 한다.
     */
    fun findActiveAccessToken(accessToken: String, now: Instant): ActiveOAuthAccessToken?
}

/**
 * 살아 있는 OAuth access 토큰. [scopes] 는 그 토큰에 실린 범위다 — refresh 때 클라이언트가 더 좁은 범위를 요청할 수 있어
 * (RFC 6749 §6) 위임이 허락한 범위보다 좁을 수 있다(APP-1461).
 */
data class ActiveOAuthAccessToken(val authorizationId: String, val scopes: Set<String>)

/** 동의 화면에 보일 진행 중 인가 요청. [authorizationId]·[registeredClientId] 는 OAuth 자격이 가리킬 SAS 기록이다. */
data class PendingAgentOAuthConsent(
    val state: String,
    val authorizationId: String,
    val registeredClientId: String,
    val clientId: String,
    val clientName: String,
    val redirectHost: String,
    val scopes: Set<String>,
)
