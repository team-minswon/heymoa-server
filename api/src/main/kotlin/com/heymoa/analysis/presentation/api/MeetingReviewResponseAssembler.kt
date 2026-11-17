package com.heymoa.analysis.presentation.api

import com.heymoa.analysis.application.AssigneeHandler
import com.heymoa.analysis.application.MeetingReviewSuggestionHandler
import com.heymoa.analysis.application.ReplacementTargetHandler
import com.heymoa.analysis.application.dto.MeetingReviewSnapshot
import com.heymoa.analysis.presentation.api.dto.MeetingReviewResponse
import org.springframework.stereotype.Component

@Component
class MeetingReviewResponseAssembler(
    private val assignees: AssigneeHandler,
    private val suggestions: MeetingReviewSuggestionHandler,
    private val replacementTargets: ReplacementTargetHandler,
) {
    fun assemble(noteId: String, snapshot: MeetingReviewSnapshot): MeetingReviewResponse {
        val suggested = suggestions.suggestions(noteId, snapshot.items)
        val suggestedAssignees = suggested.values.flatMap { suggestion ->
            suggestion.taskChanges.mapNotNull { it.assignee?.value } + listOfNotNull(suggestion.assignment?.assignee)
        }.mapNotNull { it.toAssignee(noteId) }
        return MeetingReviewResponse.from(
            noteId,
            snapshot,
            assignees.resolveOnNote(noteId, snapshot.items.mapNotNull { it.assignee } + suggestedAssignees),
            suggested,
            replacementTargets.targets(noteId, suggested.values),
            replacementTargets.taskOrigins(noteId, suggested.values),
        )
    }
}
