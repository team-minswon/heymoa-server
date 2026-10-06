package com.heymoa.agentdelegation.application

/**
 * 외부 에이전트 OAuth 인가 기록(Spring Authorization Server 가 관리)을 application 이 SAS 를 모른 채 다루는 자리(APP-886).
 * 구현은 OAuth 가 켜졌을 때만 있다(`infra/oauth`).
 */
interface AgentOAuthAuthorizations {
    /** [userId] 가 시작해 동의를 기다리는 인가 요청. 없거나, 동의가 이미 끝났거나, 다른 사람의 것이면 null 이다. */
    fun findPendingConsent(state: String, userId: String): PendingAgentOAuthConsent?

    /**
     * 허락한다. SAS 동의 처리가 state·주체·클라이언트를 다시 검사하고 인가 코드를 만들어 기록에 저장한다. 그사이 요청이
     * 사라졌으면 [com.heymoa.agentdelegation.application.exception.AgentOAuthRequestNotFoundException] 이다.
     *
     * @return 인가 코드와 에이전트의 state 를 붙인 돌아갈 주소
     */
    fun approve(consent: PendingAgentOAuthConsent, userId: String): String

    /** 거절한다. SAS 가 인가 기록을 지우고, `error=access_denied` 를 붙인 돌아갈 주소를 돌려준다. */
    fun deny(consent: PendingAgentOAuthConsent, userId: String): String
}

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
