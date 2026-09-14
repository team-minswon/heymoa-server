package com.heymoa.workspace.domain

/**
 * workspace 가 아웃박스로 내보내는 이벤트. **아웃박스는 이 목록을 모른다** -- 공용 enum 을 두면
 * 모든 도메인이 거기에 자기 이벤트를 등록하러 오고 의존이 거꾸로 흐른다.
 */
enum class WorkspaceOutboxEvent {
    MEMBER_INVITED,
}
