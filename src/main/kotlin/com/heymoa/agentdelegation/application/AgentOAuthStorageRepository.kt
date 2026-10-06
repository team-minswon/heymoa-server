package com.heymoa.agentdelegation.application

import java.time.Instant

/**
 * SAS 가 관리하는 표(등록 클라이언트 `oauth2_registered_client`, 인가 기록 `oauth2_authorization`)에 대한 우리 쪽 잠금과
 * 정리. 읽기·저장은 SAS 저장소가 한다. 지우는 것은 모두 지운 수를 돌려준다.
 *
 * **SAS 는 인가 기록을 잠그지 않는다** — 읽고 판단하고 통째로 다시 쓴다. 같은 기록을 두 요청이 동시에 다루면(같은 코드의
 * 이중 교환, 같은 동의의 허락과 거절, 교환과 정리) 둘 다 옛 상태로 판단한다. 그래서 그 길들은 트랜잭션 안에서 이 잠금을
 * 먼저 잡고 SAS 를 부른다(APP-886).
 */
interface AgentOAuthStorageRepository {
    /** 동의를 기다리는 인가 기록을 state 로 찾아 행을 잠근다. 없으면 아무것도 잠그지 않는다. */
    fun lockAuthorizationByState(state: String)

    /** 인가 코드가 이 값(저장된 digest)인 인가 기록의 행을 잠근다. 없으면 아무것도 잠그지 않는다. */
    fun lockAuthorizationByCode(storedCode: String)

    /**
     * [issuedBefore] 전에 등록했고, 인가 기록도 OAuth 연결도 없는 클라이언트를 지운다. 한 번이라도 연결이 생긴 등록은
     * 인가 기록이 정리돼도 남는다(APP-886) — 등록을 저장해 둔 에이전트가 다음 로그인 때 없는 `client_id` 로 막히지 않게.
     */
    fun deleteUnusedClientsIssuedBefore(issuedBefore: Instant): Int

    /** 동의 전에 멈춘 인가 기록(코드가 없다) 가운데 [createdBefore] 전에 만든 것을 지운다. 위임은 허락 때 생기므로 없다. */
    fun deleteAbandonedAuthorizations(createdBefore: Instant): Int

    /**
     * 인가 코드가 [now] 전에 만료됐는데 교환되지 않은(access 토큰이 없는) 기록을 그 OAuth 자격·위임과 함께 지운다. 토큰이
     * 나간 적이 없어 위임에는 사용 내역이 없다. 만료된 코드의 교환은 SAS 가 거절하므로 진행 중인 교환과 겹치지 않는다.
     */
    fun deleteUnexchangedAuthorizations(now: Instant): Int

    /**
     * access 토큰이 [expiredBefore] 전에 만료됐고 refresh 토큰이 없는 기록을 지운다. 자격과 위임은 남는다 — 위임은
     * 회수·유휴 만료 규칙대로 목록에 남고, 자격은 「연결이 생긴 적 있음」의 근거다.
     */
    fun deleteFinishedAuthorizations(expiredBefore: Instant): Int
}
