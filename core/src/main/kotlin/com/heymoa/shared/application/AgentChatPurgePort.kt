package com.heymoa.shared.application

/** 부르는 쪽 트랜잭션에서 돌고 지운 대화 수를 돌려줍니다. */
interface AgentChatPurgePort {
    fun deleteAllInWorkspace(workspaceId: String): Int

    fun deleteAllOfUser(userId: String): Int

    fun deleteAllAboutProject(projectId: String, workspaceId: String): Int
}
