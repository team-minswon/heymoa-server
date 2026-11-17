package com.heymoa.agentdelegation.application

import java.time.Instant

/** SAS 는 인가 기록을 잠그지 않고 읽고 판단하고 통째로 다시 씁니다. 같은 기록을 다루는 길은 트랜잭션 안에서 이 잠금을 먼저 잡고 SAS 를 부릅니다. */
interface AgentOAuthStorageRepository {
    fun lockAuthorizationByState(state: String)

    fun lockAuthorizationByCode(storedCode: String)

    fun lockAuthorizationByRefreshToken(storedRefreshToken: String): String?

    fun retireRefreshToken(retired: RetiredRefreshToken)

    fun findRetiredRefreshToken(storedRefreshToken: String): RetiredRefreshToken?

    fun deleteExpiredRetiredRefreshTokens(now: Instant): Int

    fun deleteUnusedClientsIssuedBefore(issuedBefore: Instant): Int

    fun deleteAbandonedAuthorizations(createdBefore: Instant): Int

    fun deleteUnexchangedAuthorizations(now: Instant): Int

    fun deleteFinishedAuthorizations(expiredBefore: Instant): Int
}

data class RetiredRefreshToken(
    val storedValue: String,
    val authorizationId: String,
    val retiredAt: Instant,
    val expiresAt: Instant,
)
