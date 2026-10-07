package com.heymoa.analysis.presentation.api

import com.heymoa.analysis.application.AddMeetingReviewItemService
import com.heymoa.analysis.application.AssigneeHandler
import com.heymoa.analysis.application.GetMeetingReviewService
import com.heymoa.analysis.application.GetMeetingReviewSummaryService
import com.heymoa.analysis.application.MeetingReviewSuggestionHandler
import com.heymoa.analysis.application.ReplacementTargetHandler
import com.heymoa.analysis.application.UpdateMeetingReviewItemService
import com.heymoa.analysis.application.dto.MeetingReviewSnapshot
import com.heymoa.analysis.presentation.api.dto.AddMeetingReviewItemRequest
import com.heymoa.analysis.presentation.api.dto.MeetingReviewResponse
import com.heymoa.analysis.presentation.api.dto.MeetingReviewSummaryResponse
import com.heymoa.analysis.presentation.api.dto.UpdateMeetingReviewItemRequest
import com.heymoa.common.presentation.api.response.AppResponse
import com.heymoa.common.presentation.api.security.UserPrincipal
import jakarta.validation.Valid
import org.springframework.http.HttpStatus
import org.springframework.http.ResponseEntity
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PatchMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController

@RestController
@RequestMapping("/v1/notes/{noteId}/meeting-review")
class MeetingReviewController(
    private val get: GetMeetingReviewService,
    private val add: AddMeetingReviewItemService,
    private val update: UpdateMeetingReviewItemService,
    private val assignees: AssigneeHandler,
    private val suggestions: MeetingReviewSuggestionHandler,
    private val getSummary: GetMeetingReviewSummaryService,
    private val replacementTargets: ReplacementTargetHandler,
) {
    @GetMapping
    fun getMeetingReview(
        @AuthenticationPrincipal principal: UserPrincipal,
        @PathVariable noteId: String,
    ): ResponseEntity<AppResponse<MeetingReviewResponse>> {
        val result = get(principal.userId, noteId)
        return ResponseEntity.ok(AppResponse.success(response(noteId, result)))
    }

    @GetMapping("/summary")
    fun getMeetingReviewSummary(
        @AuthenticationPrincipal principal: UserPrincipal,
        @PathVariable noteId: String,
    ): ResponseEntity<AppResponse<MeetingReviewSummaryResponse>> {
        val summary = getSummary(principal.userId, noteId)
        return ResponseEntity.ok(AppResponse.success(MeetingReviewSummaryResponse.from(noteId, summary)))
    }

    @PostMapping("/items")
    fun createMeetingReviewItem(
        @AuthenticationPrincipal principal: UserPrincipal,
        @PathVariable noteId: String,
        @Valid @RequestBody request: AddMeetingReviewItemRequest,
    ): ResponseEntity<AppResponse<MeetingReviewResponse>> {
        val snapshot = add(
            principal.userId,
            noteId,
            request.expectedReviewVersion,
            request.kind,
            request.content,
            request.citations.map { it.toCitation() },
            request.assignee?.toAssignee(noteId),
            request.due,
            request.topicOrdinal,
        )
        return ResponseEntity.status(HttpStatus.CREATED).body(AppResponse.success(response(noteId, snapshot)))
    }

    @PatchMapping("/items/{itemId}")
    fun updateMeetingReviewItem(
        @AuthenticationPrincipal principal: UserPrincipal,
        @PathVariable noteId: String,
        @PathVariable itemId: String,
        @Valid @RequestBody request: UpdateMeetingReviewItemRequest,
    ): ResponseEntity<AppResponse<MeetingReviewResponse>> {
        val snapshot =
            update(principal.userId, noteId, itemId, request.toCommand(noteId))
        return ResponseEntity.ok(AppResponse.success(response(noteId, snapshot)))
    }

    private fun response(noteId: String, snapshot: MeetingReviewSnapshot): MeetingReviewResponse {
        val suggested = suggestions.suggestions(noteId, snapshot.items)
        val suggestedAssignees = suggested.values.flatMap { suggestion ->
            suggestion.taskChanges.mapNotNull { it.assignee?.value } + listOfNotNull(suggestion.assignment?.assignee)
        }.mapNotNull { it.toAssignee(noteId) }
        return MeetingReviewResponse.from(
            noteId,
            snapshot,
            assignees.resolve(snapshot.items.mapNotNull { it.assignee } + suggestedAssignees),
            suggested,
            replacementTargets.targets(noteId, suggested.values),
        )
    }
}
