package com.heymoa.agentdelegation.domain

/**
 * 위임을 증명하는 연결 자격. 위임 하나에 자격은 하나다.
 *
 * - 개인 토큰([AgentCredentialKind.PERSONAL_TOKEN]): 원문은 저장하지 않는다 — digest 로 찾고, 화면에는 [tokenHint] 만 보인다
 * - OAuth([AgentCredentialKind.OAUTH], APP-886): 토큰은 SAS 인가 기록에 digest 로 있고, 자격은 그 기록([oauthAuthorizationId])과
 *   등록 클라이언트([oauthRegisteredClientId])를 가리킨다. 인가 기록이 정리돼도 자격은 「이 클라이언트로 연결이 생긴 적
 *   있음」의 근거로 남는다
 *
 * 회수·만료를 따로 갖지 않는다. 그 판정은 [AgentDelegation] 하나가 지고, 자격은 어느 위임을 가리키는지만 안다.
 * 종류마다 채우는 열은 DB CHECK 가 지킨다.
 *
 * 순수 도메인 모델이다 — JPA 를 모른다. 매핑은 영속 모듈의 `AgentCredentialEntity` 가 한다(APP-999). 한 번 넣으면 바뀌지 않는다.
 * [id] 는 저장 전에는 null 이다.
 */
class AgentCredential private constructor(
    val id: String?,
    val delegationId: String,
    val kind: AgentCredentialKind,
    val tokenDigest: String?,
    val tokenHint: String?,
    val oauthRegisteredClientId: String?,
    val oauthAuthorizationId: String?,
) {
    companion object {
        fun personalToken(delegationId: String, tokenDigest: String, tokenHint: String): AgentCredential =
            AgentCredential(null, delegationId, AgentCredentialKind.PERSONAL_TOKEN, tokenDigest, tokenHint, null, null)

        fun oauth(delegationId: String, registeredClientId: String, authorizationId: String): AgentCredential =
            AgentCredential(
                null,
                delegationId,
                AgentCredentialKind.OAUTH,
                null,
                null,
                registeredClientId,
                authorizationId,
            )

        /** 저장된 행에서 되살린다. 영속 모듈의 매핑만 부른다. */
        fun restore(
            id: String,
            delegationId: String,
            kind: AgentCredentialKind,
            tokenDigest: String?,
            tokenHint: String?,
            oauthRegisteredClientId: String?,
            oauthAuthorizationId: String?,
        ): AgentCredential = AgentCredential(
            id,
            delegationId,
            kind,
            tokenDigest,
            tokenHint,
            oauthRegisteredClientId,
            oauthAuthorizationId,
        )
    }
}

enum class AgentCredentialKind { PERSONAL_TOKEN, OAUTH }
