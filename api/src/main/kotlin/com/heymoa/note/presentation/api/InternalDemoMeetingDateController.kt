package com.heymoa.note.presentation.api

import com.heymoa.common.presentation.api.response.AppResponse
import com.heymoa.note.application.SetDemoMeetingDateService
import com.heymoa.note.presentation.api.dto.DemoMeetingDateRequest
import com.heymoa.note.presentation.api.dto.DemoMeetingDateResponse
import jakarta.validation.Valid
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PutMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RestController

@RestController
class InternalDemoMeetingDateController(private val setDate: SetDemoMeetingDateService) {
    @PutMapping("/internal/v1/notes/{noteId}/demo-date")
    fun set(
        @PathVariable noteId: String,
        @Valid @RequestBody request: DemoMeetingDateRequest,
    ): ResponseEntity<AppResponse<DemoMeetingDateResponse>> {
        val startedAt = setDate(request.userId, request.workspaceId, noteId, request.startedAt)
        return ResponseEntity.ok(AppResponse.success(DemoMeetingDateResponse(noteId, startedAt)))
    }
}
