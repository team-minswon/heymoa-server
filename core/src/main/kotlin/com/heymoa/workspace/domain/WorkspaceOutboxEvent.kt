package com.heymoa.workspace.domain

/**
 * workspace 가 아웃박스로 내보내는 이벤트. **아웃박스는 이 목록을 모른다** -- 공용 enum 을 두면
 * 모든 도메인이 거기에 자기 이벤트를 등록하러 오고 의존이 거꾸로 흐른다.
 */
enum class WorkspaceOutboxEvent {
    MEMBER_INVITED,

    /**
     * 워크스페이스 삭제를 한 걸음 진행한다(PRO-69, APP-1380). 큐로 안 나간다 — 디스패처가 노트 하나를 지우고 같은 이벤트를 다시
     * 쓰며, 노트가 없으면 마지막 트랜잭션을 연다. 한 걸음이 한 행이라 중간에 죽어도 남은 것만 이어 지운다.
     */
    WORKSPACE_DELETED,

    /** 삭제된 워크스페이스의 멤버 한 사람에게 가는 안내 메일. 큐 소비자가 수신자를 다시 읽고 보낸다. */
    WORKSPACE_DELETED_MAIL_REQUESTED,

    /** 탈퇴하는 유일한 관리자가 관리자를 넘겼다 — 넘겨받은 사람에게 안내 메일(PRO-69). 소비자가 워크스페이스·수신자를 다시 읽는다. */
    WORKSPACE_ADMIN_TRANSFERRED_MAIL_REQUESTED,
}
