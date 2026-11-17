package com.heymoa.agentdelegation.application.dto

import com.heymoa.project.application.dto.ProjectKnowledgeItem
import com.heymoa.proposal.domain.Proposal

sealed interface AgentSearchHits<out T> {
    data class Found<T>(val items: List<T>) : AgentSearchHits<T>

    data object Unavailable : AgentSearchHits<Nothing>
}

data class TranscriptSearchHit(val noteId: String, val startMs: Long, val text: String)

data class ProposalSearchHit(val noteId: String, val proposalId: String, val revision: Long)

data class AgendaSearchHit(val noteId: String, val agendaId: String)

data class KnowledgeSearchHit(val projectId: String, val itemId: String, val revision: Long)

data class MeetingRecordSearchHit(val noteId: String, val itemId: String, val revision: Long)

enum class AgentSearchTarget { TRANSCRIPT, PROPOSAL, AGENDA, KNOWLEDGE, MEETING_RECORD }

data class AgentSearchQuery(
    val query: String,
    val targets: Set<AgentSearchTarget>,
    val projectId: String?,
    val meetingIds: List<String>?,
    val limit: Int,
)

data class AgentTranscriptSearchItem(val meetingId: String, val segmentId: String, val atMs: Long, val text: String)

data class AgentProposalEvidence(val segmentId: String, val atMs: Long)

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
    val allUnavailable: Boolean
        get() = listOfNotNull(transcripts, proposals, agendas, knowledge, meetingRecords)
            .all { it == AgentSearchHits.Unavailable }
}
