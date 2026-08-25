package com.heymoa.agentchat.infra.persistence

import com.heymoa.agentchat.domain.AgentChat
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Modifying
import org.springframework.data.jpa.repository.Query
import java.time.Instant

interface AgentChatJpaRepository : JpaRepository<AgentChat, String> {
    fun findByIdAndUserId(id: String, userId: String): AgentChat?

    /** 축이 하나로 줄었다 — 예전에는 노트 축과 워크스페이스 축에 각각 찾는 메서드가 있었다. */
    fun findByUserIdAndWorkspaceIdAndActiveIsTrue(userId: String, workspaceId: String): AgentChat?

    /**
     * `last_seq` 를 [size] 만큼 민다. **조건부가 아니라 상대 증가다** — 로드 후 더하면 동시
     * 발급에서 두 스레드가 같은 천장을 읽어 번호가 겹친다.
     *
     * `updated_at` 을 같이 미는 것이 의도다. 블록을 뗄 때가 곧 그 대화에 활동이 있을 때라,
     * 목록 정렬이 참이 되는 자리가 여기 하나이고 쿼리가 안 늘어난다.
     */
    @Modifying(clearAutomatically = true)
    @Query("update AgentChat c set c.lastSeq = c.lastSeq + :size, c.updatedAt = :now where c.id = :id")
    fun allocateSeqBlock(id: String, size: Long, now: Instant): Int
}
