package com.heymoa.analysis.application

import com.heymoa.analysis.application.dto.MeetingItemEnrichmentResult
import com.heymoa.analysis.application.dto.MeetingRelationsResult
import com.heymoa.analysis.application.dto.MeetingReviewSuggestions
import com.heymoa.analysis.domain.MeetingRelationJudgment
import com.heymoa.analysis.domain.MeetingReviewItem
import com.heymoa.shared.domain.MeetingAnalysisRegion
import org.springframework.stereotype.Component

@Component
class MeetingReviewSuggestionHandler(
    private val flow: ReadMeetingAnalysisFlowHandler,
    private val results: MeetingRelationsResultReader,
) {
    fun suggestions(noteId: String, items: List<MeetingReviewItem>): Map<String, MeetingReviewSuggestions> {
        val relations = flow.currentRequest(noteId, MeetingAnalysisRegion.RELATIONS)
            ?.callbackBody?.let(results::relations)
        val enrichment = flow.currentRequest(noteId, MeetingAnalysisRegion.ITEM_ENRICHMENT)
            ?.callbackBody?.let(results::enrichment)
        return suggestionsOf(relations, items, enrichment)
    }

    fun suggestionsOf(
        result: MeetingRelationsResult?,
        items: List<MeetingReviewItem>,
        enrichment: MeetingItemEnrichmentResult? = null,
    ): Map<String, MeetingReviewSuggestions> {
        val assignments = enrichment?.assignments.orEmpty().associateBy { it.proposal.proposalId }
        return items.mapNotNull { item ->
            val proposalId = item.originalProposalRef?.proposalId ?: return@mapNotNull null
            val replacements = result?.projectRelations.orEmpty().filter {
                it.source.proposalId == proposalId && it.endsTarget && it.judgment == MeetingRelationJudgment.PROPOSED
            }
            val taskChanges = result?.taskChanges.orEmpty().filter { it.proposal.proposalId == proposalId }
            val assignment = assignments[proposalId]
            if (replacements.isEmpty() && taskChanges.isEmpty() && assignment == null) {
                null
            } else {
                item.itemId to MeetingReviewSuggestions(replacements, taskChanges, assignment)
            }
        }.toMap()
    }
}
