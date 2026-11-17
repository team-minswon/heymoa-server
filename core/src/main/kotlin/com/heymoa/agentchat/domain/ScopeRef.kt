package com.heymoa.agentchat.domain

/**
 * `scope`·`refs` 모두 `kind`·`id` 만 저장하고, 제목은 조회 때 `ScopeRefResolver` 가 지금 값으로 덮습니다.
 * `V30` §5 의 주석은 이 판단 이전 것이고 Flyway 체크섬 때문에 못 고쳐서 여기가 정본입니다.
 */
data class ScopeRef(val kind: ScopeRefKind, val id: String, val title: String? = null)

enum class ScopeRefKind {
    NOTE,
    PROJECT,
}
