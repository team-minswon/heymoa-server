package com.heymoa.workspace.application.event

/**
 * 멤버가 워크스페이스를 떠났다 — 스스로 나갔거나 추방됐다.
 *
 * **멤버 행을 지운 트랜잭션 안에서, 워크스페이스 락을 쥔 채 낸다.** 구독자는 같은 트랜잭션에서 그 사람이 남긴
 * 위임(연동 토큰 등)을 거둔다. 커밋 뒤로 미루면 그 사이에 들어온 쓰기가 떠난 사람의 이름으로 남는다.
 */
data class WorkspaceMembershipEndedEvent(val workspaceId: String, val userId: String, val cause: Cause) {
    enum class Cause { LEAVE, REMOVE }
}
