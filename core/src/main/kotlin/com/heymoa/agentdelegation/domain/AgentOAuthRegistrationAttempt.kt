package com.heymoa.agentdelegation.domain

import java.time.Instant

/**
 * 외부 에이전트 클라이언트 자체 등록 시도 하나(APP-885). 상한을 세려고만 남기고, 하루가 지나면 정리 스케줄러가 지운다.
 *
 * 쓰고 나면 바뀌지 않는다. 순수 도메인 모델이다 — JPA 를 모른다. 매핑은 영속 모듈의 `AgentOAuthRegistrationAttemptEntity` 가
 * 한다(APP-999). [id] 는 저장 전에는 null 이다.
 */
class AgentOAuthRegistrationAttempt(val ip: String, val attemptedAt: Instant, val id: String? = null)
