package com.heymoa.agentdelegation.application

import com.heymoa.agentdelegation.application.dto.AgentAgendaSection
import com.heymoa.agentdelegation.application.dto.AgentMeetingSummary
import com.heymoa.agentdelegation.application.dto.AgentSentence
import com.heymoa.analysis.application.MeetingReviewSummaryHandler
import com.heymoa.analysis.application.dto.MeetingReviewSummary
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

@Service
class GetAgentMeetingSummaryService(
    private val scope: AgentMeetingScopeHandler,
    private val summaries: MeetingReviewSummaryHandler,
    private val reviews: AgentMeetingReviewReader,
) {
    @Transactional(readOnly = true)
    operator fun invoke(userId: String, workspaceId: String, meetingId: String): AgentMeetingSummary {
        scope.requireNote(userId, workspaceId, meetingId)
        val summary = summaries.read(meetingId)
        val review = reviews.read(meetingId)
        fun sentences(sentences: List<MeetingReviewSummary.Sentence>) =
            sentences.map { AgentSentence(it.text, review.readableItemIds(it.itemIds)) }

        return AgentMeetingSummary(
            status = summary.status,
            review = review.state,
            headline = summary.headline?.text,
            lead = summary.lead.map { it.text },
            topics = summary.topics.map {
                AgentAgendaSection(
                    agendaId = it.agendaId,
                    title = it.title,
                    completed = it.completed,
                    summary = it.summary,
                    description = sentences(it.description),
                    conclusions = sentences(it.conclusions),
                    openItems = sentences(it.openItems),
                )
            },
        )
    }
}
