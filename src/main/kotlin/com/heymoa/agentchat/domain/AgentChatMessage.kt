package com.heymoa.agentchat.domain

import com.heymoa.common.infra.persistence.AuditableEntity
import io.hypersistence.utils.hibernate.id.Tsid
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.EnumType
import jakarta.persistence.Enumerated
import jakarta.persistence.Id
import jakarta.persistence.Table
import org.hibernate.annotations.JdbcTypeCode
import org.hibernate.type.SqlTypes

/**
 * 표시용 메시지 한 행.
 *
 * 스코프를 여기가 갖는다. 대화가 아니라 메시지다 — 같은 대화에서 매 질문의 범위가 다를 수
 * 있고, 히스토리의 USER 행이 「그때 무엇을 붙였나」를 그대로 들고 있어야 지난 질문의 칩이 그려진다.
 */
@Entity
@Table(name = "agent_chat_messages")
class AgentChatMessage private constructor(
    @Column(name = "chat_id", length = 13, nullable = false)
    val chatId: String,
    /**
     * 이 행이 어느 실행 소속인가. 실패한 턴의 도구 행이 어디 것인지 알아야 화면을 그리고,
     * 재시도했을 때 앞 시도의 기록과 이번 시도가 안 섞인다.
     *
     * nullable 인 이유는 `V31` 전에 만들어진 행뿐이다 — 새 코드는 항상 채운다.
     * 턴을 지워도 이 값만 비워지고 행은 남는다(`ON DELETE SET NULL`): 대화 기록이 실행
     * 기록보다 오래 산다.
     */
    @Column(name = "turn_id", length = 13)
    val turnId: String?,
    @Enumerated(EnumType.STRING)
    @Column(length = 20, nullable = false)
    val role: AgentChatMessageRole,
    @Column(columnDefinition = "TEXT", nullable = false)
    val content: String,
    /**
     * 이 턴에 사용자가 붙인 것. USER 행에만 있다.
     *
     * 인덱스를 두지 않는다 — 언제나 `chat_id`로 이미 좁혀진 행을 읽고, 스코프로 메시지를
     * 검색하는 요구가 없다. 생기면 그때 GIN을 얹는다.
     */
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(columnDefinition = "jsonb")
    val scope: List<ScopeRef>?,
    /** 이 턴에 에이전트가 실제로 본 것. ASSISTANT 행에만 있다. */
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(columnDefinition = "jsonb")
    val refs: List<ScopeRef>?,
    @Column(name = "tool_name", length = 100)
    val toolName: String?,
    @Column(name = "tool_decision", length = 20)
    val toolDecision: String?,
    @Column(name = "tool_status", length = 20)
    val toolStatus: String?,
    @Column(name = "tool_url", columnDefinition = "TEXT")
    val toolUrl: String?,
    /**
     * 턴을 만든 순간 범위 노트의 상태. USER 행에만 있고, 시작과 재개 요청이 같은 값을 싣는다.
     * 옛 행과 범위에 노트가 없는 턴은 비어 있다.
     */
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "note_states", columnDefinition = "jsonb")
    val noteStates: List<NoteState>? = null,
) : AuditableEntity() {
    @Id
    @Tsid
    @Column(length = 13, nullable = false, updatable = false)
    val id: String? = null

    init {
        require(content.isNotBlank()) { "메시지 내용은 비어 있을 수 없습니다." }
        when (role) {
            // `refs` 로 「이 단계가 향한 곳」을 든다.
            //
            // `scope` 는 여전히 못 든다 — 그것은 사용자가 붙인 범위라 USER 행의 것이다.
            // `refs` 는 「에이전트가 본 것」이고, 도구 한 번이 향한 회의록이 정확히 그것이다.
            //
            // 이 값이 없으면 흐를 때 서 있던 회의록 칩과 머리글의 「회의록 N건」이 턴이
            // 끝나는 순간 사라진다 — 히스토리가 스트림보다 가난해서 마지막 프레임에 화면이
            // 바뀐다. 읽는 쪽은 이미 `scope ?: refs` 로 둘을 겸해 읽는다.
            AgentChatMessageRole.TOOL -> {
                require(!toolName.isNullOrBlank()) { "TOOL 메시지는 toolName이 필수입니다." }
                require(scope == null) { "TOOL 메시지는 사용자가 붙인 범위를 가질 수 없습니다." }
            }

            AgentChatMessageRole.USER -> {
                requireNoToolFields()
                require(refs == null) { "USER 메시지는 refs를 가질 수 없습니다." }
            }

            AgentChatMessageRole.ASSISTANT -> {
                requireNoToolFields()
                require(scope == null) { "ASSISTANT 메시지는 scope를 가질 수 없습니다." }
            }

            // 생각은 문장 하나뿐이다. 도구도 범위도 근거도 안 붙는다.
            AgentChatMessageRole.THINKING -> {
                requireNoToolFields()
                require(scope == null && refs == null) { "THINKING 메시지는 스코프를 가질 수 없습니다." }
            }
        }
    }

    private fun requireNoToolFields() {
        require(toolName == null && toolDecision == null && toolStatus == null && toolUrl == null) {
            "TOOL이 아닌 메시지는 tool* 필드를 가질 수 없습니다."
        }
    }

    companion object {
        /**
         * 사용자 입력. 이 턴에 붙인 스코프를 함께 굳힌다. 빈 목록은 null로 접는다.
         *
         * 제목을 떼고 저장한다. 요청과 응답이 같은 모양(`ScopeRef`)을 쓰되 `scope`는
         * `{kind,id}`, `refs`는 `{kind,id,title}`이다(`V30` §5). 넘어오는 값에는 경계 검증이
         * 채운 제목이 붙어 있는데, 그것을 그대로 굳히면 아무도 안 읽는 제목 스냅샷이
         * 남는다 — 읽을 때 재검증이 어차피 지금 제목으로 덮고, 그 사이 이름이 바뀌거나 권한을
         * 잃어도 raw 행에는 옛 제목이 그대로 있다.
         */
        fun createUser(
            chatId: String,
            turnId: String?,
            content: String,
            scope: List<ScopeRef>,
            noteStates: List<NoteState> = emptyList(),
        ): AgentChatMessage = AgentChatMessage(
            chatId,
            turnId,
            AgentChatMessageRole.USER,
            content,
            scope.map { it.copy(title = null) }.ifEmpty { null },
            null,
            null,
            null,
            null,
            null,
            noteStates.ifEmpty { null },
        )

        /**
         * 흘린 생각 문장 하나. 델타마다 한 행이다.
         *
         * `message_end.content` 같은 완성본 프레임이 없어서 모아 둘 자리가 없다 — 모으려면
         * 「문장이 끝났다」를 server 가 판정해야 하는데, 그 판정을 여기 두면 ai 가 문장을
         * 어떻게 쪼개는지에 server 가 묶인다. 화면은 어차피 이어 붙여 그린다.
         */
        fun createThinking(chatId: String, turnId: String?, content: String): AgentChatMessage = AgentChatMessage(
            chatId,
            turnId,
            AgentChatMessageRole.THINKING,
            content,
            null,
            null,
            null,
            null,
            null,
            null,
        )

        /** 확정된 답변. 실제로 본 것을 함께 굳힌다. */
        fun createAssistant(chatId: String, turnId: String?, content: String, refs: List<ScopeRef>): AgentChatMessage =
            AgentChatMessage(
                chatId,
                turnId,
                AgentChatMessageRole.ASSISTANT,
                content,
                null,
                refs.ifEmpty { null },
                null,
                null,
                null,
                null,
            )

        /**
         * 도구 한 번의 기록. `refs` 는 그 도구가 향한 곳이다(회의록·프로젝트).
         *
         * 제목을 떼고 저장한다 — `createUser` 와 같은 이유다. 읽을 때
         * `ScopeRefResolver` 가 지금 제목으로 덮으므로 굳혀 둔 제목은 아무도 안 읽고,
         * 그 사이 이름이 바뀌거나 권한을 잃으면 raw 행만 옛 제목을 들고 남는다.
         */
        fun createTool(
            chatId: String,
            turnId: String?,
            content: String,
            toolName: String,
            toolDecision: String?,
            toolStatus: String?,
            toolUrl: String?,
            refs: List<ScopeRef>? = null,
        ): AgentChatMessage = AgentChatMessage(
            chatId,
            turnId,
            AgentChatMessageRole.TOOL,
            content,
            null,
            refs?.map { it.copy(title = null) }?.ifEmpty { null },
            toolName,
            toolDecision,
            toolStatus,
            toolUrl,
        )
    }
}
