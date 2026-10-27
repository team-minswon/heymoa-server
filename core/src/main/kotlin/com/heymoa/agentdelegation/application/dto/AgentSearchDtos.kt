package com.heymoa.agentdelegation.application.dto

/**
 * ai 대상 검색 한 번의 결과(APP-1463). 대상마다 따로 실패하므로 예외가 아니라 값으로 가른다 — 다섯을 병렬로 모으는 자리에서
 * 하나의 실패가 나머지를 지우지 않게. 왜 못 썼는지는 클라이언트가 로그로 남기고 여기 싣지 않는다. 부르는 쪽이 할 일은 같다.
 */
sealed interface AgentSearchHits<out T> {
    /** ai 의 순위순이다. */
    data class Found<T>(val items: List<T>) : AgentSearchHits<T>

    data object Unavailable : AgentSearchHits<Nothing>
}

/** 전사 조각. [text] 는 ai 가 색인한 조각 본문이다 — server 가 같은 조각을 되찾을 수 없어 ai 가 싣는다. */
data class TranscriptSearchHit(val noteId: String, val startMs: Long, val text: String)

data class ProposalSearchHit(val noteId: String, val proposalId: String, val revision: Long)

data class AgendaSearchHit(val noteId: String, val agendaId: String)

data class KnowledgeSearchHit(val projectId: String, val itemId: String, val revision: Long)

data class MeetingRecordSearchHit(val noteId: String, val itemId: String, val revision: Long)
