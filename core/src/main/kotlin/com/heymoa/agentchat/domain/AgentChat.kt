package com.heymoa.agentchat.domain

import com.heymoa.shared.domain.Language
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
 *
 * 사용자 이름 변경과 AI 제목은 이 모델을 거치지 않고 저장소의 UPDATE 로 바꾼다(APP-1431) — 목록 정렬 시각(`updatedAt`)을 안
 * 건드리고, AI 제목은 그 사이 사용자가 바꿨으면 버리는 조건부 UPDATE 여야 해서다.
 */
class AgentChat private constructor(
    val id: String?,
    val userId: String,
    val workspaceId: String,
    title: String?,
    titleSource: AgentChatTitleSource?,
    val createdAt: Instant,
    val updatedAt: Instant,
    val language: Language?,
) {
    var title: String = normalizeTitle(title)
        protected set

    /** 생성 때 제목을 직접 줬으면 사용자 제목이다. */
    var titleSource: AgentChatTitleSource =
        titleSource ?: if (this.title == DEFAULT_TITLE) AgentChatTitleSource.DEFAULT else AgentChatTitleSource.USER
        protected set

    /**
     * 첫 질문이 대화 제목이 된다. 아직 기본값일 때만 바꾼다 — 두 번째 질문이 제목을
     * 갈아치우면 목록에서 대화를 못 찾는다.
     *
     * 범위 칩은 이름으로 풀지 않고 뺀다(APP-1431) — 풀면 제목이 회의록 이름으로 채워져 대화끼리 구별이 안 된다. 칩만 있는
     * 질문이면 `새 대화` 로 남는다. 순서가 「빼기 → 한 줄로 → 앞 200자」다. 빼기가 자르기보다 먼저다 — 뒤에 빼면 200자 경계에서
     * 마커가 반쯤 잘린 채 남는다.
     *
     * [normalizeTitle]과 달리 여기서는 상한을 넘겨도 자른다. 사용자가 쓴 질문은 길이를
     * 스스로 못 맞추므로, 거절하면 질문 자체가 막힌다.
     *
     * 바꿨으면 true. 저장은 부르는 쪽이 조건부 UPDATE 로 한다 — 그 사이 사용자가 바꾼 이름을 덮지 않게.
     */
    fun titleFromFirstQuestion(message: String): Boolean {
        if (titleSource != AgentChatTitleSource.DEFAULT) return false
        val candidate = questionTitleOf(message)
        if (candidate.isEmpty()) return false
        title = candidate
        titleSource = AgentChatTitleSource.QUESTION
        return true
    }

    companion object {
        const val MAX_TITLE_LENGTH = 200
        const val DEFAULT_TITLE = "새 대화"

        /** 사용자가 짓는 이름과 AI 제목의 상한. 첫 질문 제목(200자)보다 짧다 — 목록 한 줄에 읽히는 길이다. */
        const val MAX_NAMED_TITLE_LENGTH = 100

        private val SPACES = Regex("\\s{2,}")

        fun create(userId: String, workspaceId: String, title: String?): AgentChat =
            AgentChat(null, userId, workspaceId, title, null, Instant.EPOCH, Instant.EPOCH, null)

        /** 저장된 행에서 되살린다. 영속 모듈의 매핑만 부른다. */
        fun restore(
            id: String,
            userId: String,
            workspaceId: String,
            title: String,
            titleSource: AgentChatTitleSource,
            createdAt: Instant,
            updatedAt: Instant,
            language: Language? = null,
        ): AgentChat = AgentChat(id, userId, workspaceId, title, titleSource, createdAt, updatedAt, language)

        /** 질문에서 범위 칩을 뺀 한 줄(앞 200자). 칩만 있으면 빈 문자열이다 — 첫 질문 제목과 AI 제목 요청이 같은 값을 쓴다. */
        fun questionTitleOf(message: String): String = namedTitleOf(ScopeMarkers.strip(message)).take(MAX_TITLE_LENGTH)

        /** 한 줄로 접고 연속 공백을 하나로 줄인다. 이름 변경·AI 제목·첫 질문 제목이 같은 규칙을 쓴다. */
        fun namedTitleOf(value: String): String = singleLine(value).replace(SPACES, " ")

        private fun normalizeTitle(value: String?): String {
            val normalized = value?.let(::singleLine).orEmpty()
            if (normalized.isEmpty()) return DEFAULT_TITLE
            require(normalized.length <= MAX_TITLE_LENGTH) { "대화 제목은 ${MAX_TITLE_LENGTH}자 이하여야 합니다." }
            return normalized
        }
    }
}
