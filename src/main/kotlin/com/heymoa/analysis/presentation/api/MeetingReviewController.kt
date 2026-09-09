package com.heymoa.analysis.presentation.api

import com.heymoa.analysis.application.AddMeetingReviewItemService
import com.heymoa.analysis.application.CreateMeetingReviewService
import com.heymoa.analysis.application.GetMeetingReviewService
import com.heymoa.analysis.application.UpdateMeetingReviewItemService
import com.heymoa.analysis.presentation.api.dto.AddMeetingReviewItemRequest
import com.heymoa.analysis.presentation.api.dto.MeetingReviewResponse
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
    private val create: CreateMeetingReviewService,
    private val get: GetMeetingReviewService,
    private val add: AddMeetingReviewItemService,
    private val update: UpdateMeetingReviewItemService,
) {
    @PostMapping
    fun createMeetingReview(
        @AuthenticationPrincipal principal: UserPrincipal,
        @PathVariable noteId: TSID,
    ): ResponseEntity<AppResponse<MeetingReviewResponse>> = ResponseEntity.ok(
        AppResponse.success(
            MeetingReviewResponse.from(noteId.toString(), create(principal.userId, noteId.toString())),
        ),
    )

    @GetMapping
    fun getMeetingReview(
        @AuthenticationPrincipal principal: UserPrincipal,
        @PathVariable noteId: TSID,
    ): ResponseEntity<AppResponse<MeetingReviewResponse>> = ResponseEntity.ok(
        AppResponse.success(
            MeetingReviewResponse.from(noteId.toString(), get(principal.userId, noteId.toString())),
        ),
    )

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
            request.assigneeText,
            request.dueText,
        )
        return ResponseEntity.status(
            HttpStatus.CREATED,
        ).body(AppResponse.success(MeetingReviewResponse.from(noteId.toString(), snapshot)))
    }

    @PatchMapping("/items/{itemId}")
    fun updateMeetingReviewItem(
        @AuthenticationPrincipal principal: UserPrincipal,
        @PathVariable noteId: TSID,
        @PathVariable itemId: TSID,
        @Valid @RequestBody request: UpdateMeetingReviewItemRequest,
    ): ResponseEntity<AppResponse<MeetingReviewResponse>> = ResponseEntity.ok(
        AppResponse.success(
            MeetingReviewResponse.from(
                noteId.toString(),
                update(principal.userId, noteId.toString(), itemId.toString(), request.toCommand()),
            ),
        ),
    )
}
