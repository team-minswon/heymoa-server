package com.heymoa.agentchat.application

/**
 * 지울 대화를 고르는 규칙(APP-1415). 대화를 지우는 길은 모두 [AgentChatDeletionHandler.delete] 에 이것을 넘긴다 — 무엇을 고르는지는
 * 이 파일이, 잠가 읽는 SQL 은 영속 모듈 `AgentChatRepositoryImpl.lockForDeletion` 한 자리가 정한다.
 *
 * 모두 대화 행을 id 순으로 `FOR UPDATE` 로 잠가 읽는다. 둘이 겹쳐도 같은 순서로 잡아 서로 물리지 않고, 늦은 쪽은 먼저 지운 행을
 * 못 본다(멱등).
 */
sealed interface AgentChatDeletionTarget {
    /** 사람이 자기 대화 하나를 지운다. 남의 대화는 고르지 않는다. */
    data class One(val chatId: String, val userId: String) : AgentChatDeletionTarget

    /**
     * 노트를 지운다 — 질문이 하나 이상이고 모든 질문의 범위가 정확히 그 노트 하나인 대화. 노트가 속한 워크스페이스의 대화만 본다.
     * 다른 노트·프로젝트·범위 없음으로 이어 물은 대화는 다른 자료에 대한 대화이기도 해서 남긴다([AgentChatNoteDeletionCleanup]).
     */
    data class OnlyAboutNote(val noteId: String, val projectId: String) : AgentChatDeletionTarget

    /**
     * 프로젝트를 지운다(APP-1420) — 질문이 하나 이상이고 모든 질문의 범위가 정확히 그 프로젝트 하나인 대화. 노트 삭제와 같은 규칙이다.
     * 프로젝트는 노트가 없어야 지워지므로 그 안 노트 범위 대화는 이미 노트 삭제가 지웠다.
     */
    data class OnlyAboutProject(val projectId: String, val workspaceId: String) : AgentChatDeletionTarget

    /** 그 사람이 워크스페이스를 떠났다(나가기·추방·탈퇴 중 나가기) — 그 워크스페이스의 그 사람 대화. */
    data class OwnedIn(val userId: String, val workspaceId: String) : AgentChatDeletionTarget

    /** 워크스페이스 삭제의 마지막 걸음 — 그 워크스페이스의 대화 전부(멤버가 아니게 된 사람 것까지). */
    data class AllIn(val workspaceId: String) : AgentChatDeletionTarget

    /** 탈퇴 정리 — 그 사람의 대화 전부. */
    data class AllOf(val userId: String) : AgentChatDeletionTarget
}
