package com.heymoa.agentchat.domain

import com.heymoa.common.domain.singleLine
import com.heymoa.common.infra.persistence.AuditableEntity
import io.hypersistence.utils.hibernate.id.Tsid
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.Id
import jakarta.persistence.Table

/**
 * 개인 에이전트 대화.
 *
 * **스코프(어느 회의록·프로젝트를 볼지)를 이 엔티티가 갖지 않는다.** 턴마다 바뀌므로 메시지
 * 행이 갖는다([AgentChatMessage.scope]). 그래서 회의록에 들어가도 대화가 갈리지 않고,
 * 회의록이 지워져도 대화는 남는다 — V30 이 `note_id` FK 를 걷어 cascade 사슬을 끊었다.
 *
 * 「유저·워크스페이스당 활성 대화 하나」는 아직 남아 있다. 축이 둘(노트·워크스페이스)에서
 * 하나로 줄었을 뿐이고, 컬럼째 걷는 것은 APP-488 이다.
 */
@Entity
@Table(name = "agent_chats")
class AgentChat private constructor(
    @Column(name = "user_id", length = 13, nullable = false)
    val userId: String,
    @Column(name = "workspace_id", length = 13, nullable = false)
    val workspaceId: String,
    title: String?,
) : AuditableEntity() {
    @Id
    @Tsid
    @Column(length = 13, nullable = false, updatable = false)
    val id: String? = null

    @Column(length = MAX_TITLE_LENGTH, nullable = false)
    var title: String = normalizeTitle(title)
        protected set

    /** 활성 세션 표시 — 새 대화 시작 시 같은 유저·워크스페이스의 기존 세션만 false로 전환된다. */
    @Column(nullable = false)
    var active: Boolean = true
        protected set

    init {
        require(userId.length == 13) { "유저 ID는 13자리여야 합니다." }
        require(workspaceId.length == 13) { "워크스페이스 ID는 13자리여야 합니다." }
    }

    fun updateTitle(title: String?) {
        this.title = normalizeTitle(title)
    }

    /**
     * 첫 질문이 대화 제목이 된다. **아직 기본값일 때만** 바꾼다 — 두 번째 질문이 제목을
     * 갈아치우면 목록에서 대화를 못 찾는다.
     *
     * 순서가 「되돌리기 → 한 줄로 → 앞 200자」다. **되돌리기가 자르기보다 먼저다** — 뒤에
     * 풀면 200자 경계에서 마커가 반쯤 잘린 채 남는다.
     *
     * [normalizeTitle]과 달리 여기서는 상한을 넘겨도 **자른다.** 사용자가 쓴 질문은 길이를
     * 스스로 못 맞추므로, 거절하면 질문 자체가 막힌다.
     */
    fun titleFromFirstQuestion(message: String) {
        if (title != DEFAULT_TITLE) return
        val candidate = singleLine(ScopeMarkers.unrender(message)).take(MAX_TITLE_LENGTH)
        if (candidate.isNotEmpty()) title = candidate
    }

    fun deactivate() {
        active = false
    }

    companion object {
        const val MAX_TITLE_LENGTH = 200
        const val DEFAULT_TITLE = "새 대화"

        fun create(userId: String, workspaceId: String, title: String?): AgentChat =
            AgentChat(userId, workspaceId, title)

        private fun normalizeTitle(value: String?): String {
            val normalized = value?.let(::singleLine).orEmpty()
            if (normalized.isEmpty()) return DEFAULT_TITLE
            require(normalized.length <= MAX_TITLE_LENGTH) { "대화 제목은 ${MAX_TITLE_LENGTH}자 이하여야 합니다." }
            return normalized
        }
    }
}
