package com.heymoa.shared.application.event

/**
 * 워크스페이스가 만들어졌다 — 가입 때 만드는 기본 워크스페이스와 사용자가 만드는 워크스페이스 둘 다.
 *
 * **워크스페이스를 저장한 트랜잭션 안에서 낸다.** 구독자(프로젝트)는 같은 트랜잭션에서 돌아, 기본 프로젝트 저장이
 * 실패하면 워크스페이스도 롤백된다. 커밋 뒤·비동기로 선언하면 이 의미가 사라진다(`EventListenerTimingBaselineTest`).
 */
data class WorkspaceCreatedEvent(val workspaceId: String)
