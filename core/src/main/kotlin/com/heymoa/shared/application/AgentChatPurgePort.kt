package com.heymoa.shared.application

/**
 * 에이전트 대화보다 낮은 층(워크스페이스·프로젝트 삭제, 탈퇴 정리)이 대화를 지우는 입구(APP-1415). 구현은 agentchat 의
 * `AgentChatDeletionHandler` 하나다 — 대화를 지우는 길이 하나라 하위 행·도는 턴 취소·`CHAT_DELETED`·`chats.changed` 가 모든
 * 경로에서 같다. 부르는 쪽 트랜잭션에서 돌고 지운 대화 수를 돌려준다.
 */
interface AgentChatPurgePort {
    fun deleteAllInWorkspace(workspaceId: String): Int

    fun deleteAllOfUser(userId: String): Int

    /** 프로젝트 삭제 — 범위가 그 프로젝트 하나뿐인 대화(APP-1420). */
    fun deleteAllAboutProject(projectId: String, workspaceId: String): Int
}
