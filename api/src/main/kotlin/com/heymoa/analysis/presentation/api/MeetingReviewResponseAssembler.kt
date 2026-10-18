package com.heymoa.analysis.presentation.api

import com.heymoa.analysis.application.AssigneeHandler
import com.heymoa.analysis.application.MeetingReviewSuggestionHandler
import com.heymoa.analysis.application.ReplacementTargetHandler
import com.heymoa.analysis.application.dto.MeetingReviewSnapshot
import com.heymoa.analysis.presentation.api.dto.MeetingReviewResponse
import org.springframework.stereotype.Component

/** 검토 스냅샷에 담당 이름·제안·교체 대상을 풀어 응답으로 조립합니다. 공개 컨트롤러와 에이전트용 내부 컨트롤러가 같이 씁니다. */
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
