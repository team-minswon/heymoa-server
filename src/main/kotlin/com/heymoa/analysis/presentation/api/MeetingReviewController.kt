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
import io.hypersistence.tsid.TSID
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
        @PathVariable noteId: TSID,
    ): ResponseEntity<AppResponse<MeetingReviewResponse>> =
        ResponseEntity.ok(AppResponse.success(response(noteId, get(principal.userId, noteId.toString()))))

    @GetMapping("/summary")
    fun getMeetingReviewSummary(
        @AuthenticationPrincipal principal: UserPrincipal,
        @PathVariable noteId: TSID,
    ): ResponseEntity<AppResponse<MeetingReviewSummaryResponse>> {
        val id = noteId.toString()
        val summary = getSummary(principal.userId, id)
        return ResponseEntity.ok(AppResponse.success(MeetingReviewSummaryResponse.from(id, summary)))
    }

    @PostMapping("/items")
    fun createMeetingReviewItem(
        @AuthenticationPrincipal principal: UserPrincipal,
        @PathVariable noteId: TSID,
        @Valid @RequestBody request: AddMeetingReviewItemRequest,
    ): ResponseEntity<AppResponse<MeetingReviewResponse>> {
        val snapshot = add(
            principal.userId,
            noteId.toString(),
            request.expectedReviewVersion,
            request.kind,
            request.content,
            request.citations.map { it.toCitation() },
            request.assignee?.toAssignee(noteId.toString()),
            request.due,
        )
        return ResponseEntity.status(HttpStatus.CREATED).body(AppResponse.success(response(noteId, snapshot)))
    }

    @PatchMapping("/items/{itemId}")
    fun updateMeetingReviewItem(
        @AuthenticationPrincipal principal: UserPrincipal,
        @PathVariable noteId: TSID,
        @PathVariable itemId: TSID,
        @Valid @RequestBody request: UpdateMeetingReviewItemRequest,
    ): ResponseEntity<AppResponse<MeetingReviewResponse>> {
        val snapshot =
            update(principal.userId, noteId.toString(), itemId.toString(), request.toCommand(noteId.toString()))
        return ResponseEntity.ok(AppResponse.success(response(noteId, snapshot)))
    }

    private fun response(noteId: TSID, snapshot: MeetingReviewSnapshot): MeetingReviewResponse {
        val id = noteId.toString()
        val suggested = suggestions.suggestions(id, snapshot.items)
        val suggestedAssignees = suggested.values.flatMap {
            it.taskChanges
        }.mapNotNull { it.assignee?.value?.toAssignee(id) }
        return MeetingReviewResponse.from(
            id,
            snapshot,
            assignees.resolve(snapshot.items.mapNotNull { it.assignee } + suggestedAssignees),
            suggested,
            replacementTargets.targets(id, suggested.values),
        )
    }
}
