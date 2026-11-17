package com.heymoa.agentchat.infra.persistence

import com.heymoa.agentchat.domain.AgentChatTitleSource
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Modifying
import org.springframework.data.jpa.repository.Query
import java.time.Instant

interface AgentChatJpaRepository : JpaRepository<AgentChatEntity, String> {
    fun findByIdAndUserId(id: String, userId: String): AgentChatEntity?

    @Modifying(flushAutomatically = true)
    @Query("update AgentChatEntity c set c.language = :language where c.id = :id and c.language is null")
    fun initializeLanguage(id: String, language: String): Int

    @Query(value = "select * from agent_chats where id = :id and user_id = :userId for update", nativeQuery = true)
    fun lockMine(id: String, userId: String): AgentChatEntity?

    @Query(
        value = """
        select * from agent_chats where user_id = :userId and workspace_id = :workspaceId order by id for update
        """,
        nativeQuery = true,
    )
    fun lockOwnedIn(userId: String, workspaceId: String): List<AgentChatEntity>

    @Query(
        value = "select * from agent_chats where workspace_id = :workspaceId order by id for update",
        nativeQuery = true,
    )
    fun lockAllIn(workspaceId: String): List<AgentChatEntity>

    @Query(value = "select * from agent_chats where user_id = :userId order by id for update", nativeQuery = true)
    fun lockAllOf(userId: String): List<AgentChatEntity>

    @Query(value = "select id from agent_chats where id = :id for key share", nativeQuery = true)
    fun lockForKeyShare(id: String): String?

    @Query(
        value = """
        select c.* from agent_chats c
        where c.workspace_id = (select p.workspace_id from projects p where p.id = :projectId)
          and exists (select 1 from agent_chat_messages m where m.chat_id = c.id and m.role = 'USER')
          and not exists (
              select 1 from agent_chat_messages m
              where m.chat_id = c.id and m.role = 'USER'
                and not (m.scope is not null and jsonb_array_length(m.scope) = 1
                         and m.scope @> jsonb_build_array(jsonb_build_object('kind', 'NOTE', 'id', cast(:noteId as text))))
          )
        order by c.id
        for update of c
        """,
        nativeQuery = true,
    )
    fun lockOnlyAboutNote(noteId: String, projectId: String): List<AgentChatEntity>

    @Query(
        value = """
        select c.* from agent_chats c
        where c.workspace_id = :workspaceId
          and exists (select 1 from agent_chat_messages m where m.chat_id = c.id and m.role = 'USER')
          and not exists (
              select 1 from agent_chat_messages m
              where m.chat_id = c.id and m.role = 'USER'
                and not (m.scope is not null and jsonb_array_length(m.scope) = 1
                         and m.scope @> jsonb_build_array(jsonb_build_object('kind', 'PROJECT', 'id', cast(:projectId as text))))
          )
        order by c.id
        for update of c
        """,
        nativeQuery = true,
    )
    fun lockOnlyAboutProject(projectId: String, workspaceId: String): List<AgentChatEntity>

    /**
     * `clearAutomatically` 를 켜지 않습니다. 턴 생성 트랜잭션 안에서 돌아, 비우면 아직 안 나간 질문 insert 와 제목 변경이 오류 없이
     * 사라집니다. 대신 `flushAutomatically` 로 먼저 내보냅니다.
     */
    @Modifying(flushAutomatically = true)
    @Query("update AgentChatEntity c set c.updatedAt = :now where c.id = :id")
    fun touch(id: String, now: Instant): Int

    @Modifying(flushAutomatically = true)
    @Query(
        """
        update AgentChatEntity c set c.title = :title, c.titleSource = :source
        where c.id = :id and c.titleSource in :onlyIfSourceIn
        """,
    )
    fun replaceTitle(
        id: String,
        title: String,
        source: AgentChatTitleSource,
        onlyIfSourceIn: Collection<AgentChatTitleSource>,
    ): Int

    @Modifying(flushAutomatically = true)
    @Query(
        """
        update AgentChatEntity c set c.title = :title, c.titleSource = :source
        where c.id = :id and c.userId = :userId
        """,
    )
    fun rename(id: String, userId: String, title: String, source: AgentChatTitleSource): Int

    @Modifying
    @Query(
        value = """
        update agent_chats set title_ai_requested_at = :now
        where id = :id and title_ai_requested_at is null and title_source in ('DEFAULT', 'QUESTION')
        """,
        nativeQuery = true,
    )
    fun markTitleAiRequested(id: String, now: Instant): Int
}
