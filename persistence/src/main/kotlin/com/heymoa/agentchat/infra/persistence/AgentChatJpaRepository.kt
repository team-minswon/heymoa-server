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

    /** `idx_agent_chats_user_workspace_updated` 의 앞 두 열로 읽는다. */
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

    /**
     * 질문 행(`USER`)만 본다. 범위가 비면 `scope` 가 null 로 저장되므로 「모든 질문이 이 노트 하나」에서 빠진다. 워크스페이스로
     * 먼저 좁히고(`idx_agent_chats_workspace_id`) 메시지는 `chat_id` 인덱스로 읽는다.
     */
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

    /** [lockOnlyAboutNote] 와 같은 규칙으로 범위가 이 프로젝트 하나뿐인 대화. */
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
     * 정렬이 참이 되는 자리다. 목록이 `updated_at` 역순인데 메시지도 턴도 다른 표라,
     * 대화 행 자체를 건드리는 것이 없으면 정렬이 조용히 생성 역순이 되고 「옛 대화에 이어
     * 쓰면 위로 올라온다」가 화면상 멀쩡한 채로 거짓이 된다.
     *
     * 턴 시작마다 민다 — 대화 A 를 쓰고 B 를 쓰고 다시 A 에 질문하면 A 가 위로 와야 한다.
     *
     * `clearAutomatically` 를 안 켠다. 이 UPDATE 는 턴 생성 트랜잭션 안에서 도는데,
     * 그때 아직 안 나간 질문 행 insert 와 제목 변경이 컨텍스트에 있다. 비우면 그것들이
     * 통째로 사라진다 — 오류 없이 질문이 없어진다. 대신 `flushAutomatically` 로 그것들을
     * 먼저 내보내고, 그 뒤에 이 UPDATE 가 시각을 덮는다.
     */
    @Modifying(flushAutomatically = true)
    @Query("update AgentChatEntity c set c.updatedAt = :now where c.id = :id")
    fun touch(id: String, now: Instant): Int

    /** 제목 UPDATE 셋은 `updatedAt` 을 안 민다 — 이름만 바꿨다고 목록 맨 위로 오면 안 된다(APP-1431). */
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
