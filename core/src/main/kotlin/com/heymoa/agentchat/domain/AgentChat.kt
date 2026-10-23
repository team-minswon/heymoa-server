package com.heymoa.agentchat.domain

import com.heymoa.shared.domain.singleLine
import java.time.Instant

/**
 * 개인 에이전트 대화.
 *
 * 스코프(어느 회의록·프로젝트를 볼지)를 이 엔티티가 갖지 않는다. 턴마다 바뀌므로 메시지
 * 행이 갖는다([AgentChatMessage.scope]). 그래서 회의록에 들어가도 대화가 갈리지 않는다. 회의록을 지우면 모든 질문이 그
 * 회의록만 본 대화만 함께 지워지고(APP-1409, `AgentChatNoteDeletionCleanup`) 다른 대화는 남는다.
 *
 * 순수 도메인 모델이다 — JPA 를 모른다. 매핑은 영속 모듈의 `AgentChatEntity` 가 한다(APP-999).
 * [id] 는 저장 전에는 null 이고 [createdAt]·[updatedAt] 은 저장 전에는 [Instant.EPOCH] 이다(전에 감사 기반 클래스가 그랬듯).
 * 저장 뒤 값은 `save` 가 돌려준 인스턴스에 채워진다.
 */
class AgentChat private constructor(
    val id: String?,
    val userId: String,
    val workspaceId: String,
    title: String?,
    val createdAt: Instant,
    val updatedAt: Instant,
) {
    var title: String = normalizeTitle(title)
        protected set

    fun updateTitle(title: String?) {
        this.title = normalizeTitle(title)
    }

    /**
     * 첫 질문이 대화 제목이 된다. 아직 기본값일 때만 바꾼다 — 두 번째 질문이 제목을
     * 갈아치우면 목록에서 대화를 못 찾는다.
     *
     * 순서가 「되돌리기 → 한 줄로 → 앞 200자」다. 되돌리기가 자르기보다 먼저다 — 뒤에
     * 풀면 200자 경계에서 마커가 반쯤 잘린 채 남는다.
     *
     * [normalizeTitle]과 달리 여기서는 상한을 넘겨도 자른다. 사용자가 쓴 질문은 길이를
     * 스스로 못 맞추므로, 거절하면 질문 자체가 막힌다.
     */
    fun titleFromFirstQuestion(message: String) {
        if (title != DEFAULT_TITLE) return
        val candidate = singleLine(ScopeMarkers.unrender(message)).take(MAX_TITLE_LENGTH)
        if (candidate.isNotEmpty()) title = candidate
    }

    companion object {
        const val MAX_TITLE_LENGTH = 200
        const val DEFAULT_TITLE = "새 대화"

        fun create(userId: String, workspaceId: String, title: String?): AgentChat =
            AgentChat(null, userId, workspaceId, title, Instant.EPOCH, Instant.EPOCH)

        /** 저장된 행에서 되살린다. 영속 모듈의 매핑만 부른다. */
        fun restore(
            id: String,
            userId: String,
            workspaceId: String,
            title: String,
            createdAt: Instant,
            updatedAt: Instant,
        ): AgentChat = AgentChat(id, userId, workspaceId, title, createdAt, updatedAt)

        private fun normalizeTitle(value: String?): String {
            val normalized = value?.let(::singleLine).orEmpty()
            if (normalized.isEmpty()) return DEFAULT_TITLE
            require(normalized.length <= MAX_TITLE_LENGTH) { "대화 제목은 ${MAX_TITLE_LENGTH}자 이하여야 합니다." }
            return normalized
        }
    }
}
