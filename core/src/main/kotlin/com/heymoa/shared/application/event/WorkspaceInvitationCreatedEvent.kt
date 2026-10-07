package com.heymoa.shared.application.event

/**
 * 가입한 사용자에게 워크스페이스 초대가 만들어졌다. 미가입 이메일 초대에는 내지 않는다.
 *
 * **초대를 저장한 트랜잭션 안에서 낸다.** 구독자(알림)는 같은 트랜잭션에서 돌아, 알림 저장이 실패하면 초대도
 * 롤백된다. 커밋 뒤·비동기로 선언하면 이 의미가 사라진다(`EventListenerTimingBaselineTest`).
 */
data class WorkspaceInvitationCreatedEvent(val inviteeUserId: String, val invitationId: String)
