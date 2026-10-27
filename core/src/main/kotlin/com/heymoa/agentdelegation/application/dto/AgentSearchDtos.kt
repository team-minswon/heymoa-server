package com.heymoa.agentdelegation.application.dto

import com.heymoa.project.application.dto.ProjectKnowledgeItem
import com.heymoa.proposal.domain.Proposal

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

/** MCP `search` 가 고를 수 있는 대상. 고르지 않은 대상은 ai 에 묻지 않는다. */
enum class AgentSearchTarget { TRANSCRIPT, PROPOSAL, AGENDA, KNOWLEDGE, MEETING_RECORD }

/**
 * [meetingIds] 를 주면 그 회의들 안에서만, [projectId] 를 주면 그 프로젝트 안에서만 찾는다. 지식은 프로젝트 단위라 회의를 주면
 * 그 회의들의 프로젝트에서 찾는다.
 */
data class AgentSearchQuery(
    val query: String,
    val targets: Set<AgentSearchTarget>,
    val projectId: String?,
    val meetingIds: List<String>?,
    val limit: Int,
)

/** 전사 조각. [segmentId] 는 조각이 시작하는 발화다. [text] 는 회의 참석자가 한 말이다. */
data class AgentTranscriptSearchItem(val meetingId: String, val segmentId: String, val atMs: Long, val text: String)

/** 명제 인용 발화. 원문은 싣지 않는다. */
data class AgentProposalEvidence(val segmentId: String, val atMs: Long)

/**
 * 명제의 지금 판. 사람 검토 전의 AI 정리다. [recordItemId] 는 승인된 회의에서 이 명제를 원본으로 둔 회의록 항목이고, 그때만
 * 채운다.
 */
data class AgentProposalSearchItem(
    val proposal: Proposal,
    val meetingId: String,
    val recordItemId: String?,
    val evidence: List<AgentProposalEvidence>,
)

data class AgentAgendaSearchItem(
    val agendaId: String,
    val meetingId: String,
    val title: String,
    val completed: Boolean,
    val summary: String?,
)

data class AgentKnowledgeSearchItem(val projectId: String, val item: ProjectKnowledgeItem)

data class AgentMeetingRecordSearchItem(val meetingId: String, val record: AgentMeetingRecordItem)

/**
 * 대상마다 ai 순위순이다. 다시 읽어 거른 자리를 채우지 않는다. 고르지 않은 대상은 null 이다. [meetingTitles] 는 노트 대상 결과가
 * 가리킨 회의의 제목이다 — 지식 결과의 회의는 부르는 쪽이 출처와 함께 읽는다.
 */
data class AgentSearchResult(
    val projectId: String?,
    val meetingCount: Int,
    val transcripts: AgentSearchHits<AgentTranscriptSearchItem>?,
    val proposals: AgentSearchHits<AgentProposalSearchItem>?,
    val agendas: AgentSearchHits<AgentAgendaSearchItem>?,
    val knowledge: AgentSearchHits<AgentKnowledgeSearchItem>?,
    val meetingRecords: AgentSearchHits<AgentMeetingRecordSearchItem>?,
    val meetingTitles: Map<String, String>,
) {
    /** 고른 대상이 모두 쓸 수 없었다. 빈 결과와 다르다 — 「없음」으로 읽히면 안 된다. */
    val allUnavailable: Boolean
        get() = listOfNotNull(transcripts, proposals, agendas, knowledge, meetingRecords)
            .all { it == AgentSearchHits.Unavailable }
}
