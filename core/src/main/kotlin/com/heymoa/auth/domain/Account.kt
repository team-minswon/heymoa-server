package com.heymoa.auth.domain

import java.time.Instant

/**
 * 외부 로그인 계정과 사용자의 연결이다. 순수 도메인 모델이다 — JPA 를 모른다. 매핑은 영속 모듈의 `AccountEntity` 가 한다(APP-959).
 *
 * [id] 와 감사 시각은 **저장 전에는 null** 이고 `save` 가 돌려준 인스턴스에 채워진다. 만든 뒤 바뀌는 값이 없다.
 */
class Account private constructor(
    val id: String?,
    val userId: String,
    val provider: AccountProvider,
    val accountId: String,
    val createdAt: Instant?,
    val updatedAt: Instant?,
) {
    companion object {
        fun create(userId: String, provider: AccountProvider, accountId: String): Account =
            Account(null, userId, provider, accountId, null, null)

        /** 저장된 행에서 되살린다. 영속 모듈의 매핑만 부른다. */
        fun restore(
            id: String,
            userId: String,
            provider: AccountProvider,
            accountId: String,
            createdAt: Instant,
            updatedAt: Instant,
        ): Account = Account(id, userId, provider, accountId, createdAt, updatedAt)
    }
}
