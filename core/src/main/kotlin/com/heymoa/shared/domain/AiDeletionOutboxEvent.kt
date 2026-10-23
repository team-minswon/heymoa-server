package com.heymoa.shared.domain

/**
 * ai 에 「이 단위를 지웠다」를 알리는 아웃박스 이벤트(PRO-69, docs `contracts/server-ai.md`). 워크스페이스 삭제(프로젝트·채팅)와
 * 탈퇴(개인 채팅)가 함께 쓰므로 이름을 여기 둔다. 페이로드는 `{projectId|chatId, deletedAt}` 이고 `deletedAt` 은 오프셋 있는
 * ISO-8601 이다. ai 소비는 멱등이다.
 */
enum class AiDeletionOutboxEvent {
    PROJECT_DELETED,
    CHAT_DELETED,
}
