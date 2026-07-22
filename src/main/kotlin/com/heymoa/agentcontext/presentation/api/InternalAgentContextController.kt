package com.heymoa.agentcontext.presentation.api

import com.heymoa.agentcontext.application.GetInternalNoteContextService
import com.heymoa.agentcontext.application.GetInternalWorkspaceNotesService
import com.heymoa.agentcontext.application.InternalApiAccessHandler
import com.heymoa.agentcontext.presentation.api.dto.InternalNoteContextResponse
import com.heymoa.agentcontext.presentation.api.dto.InternalWorkspaceNotesResponse
import com.heymoa.common.presentation.api.response.AppResponse
import jakarta.validation.constraints.Size
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.RequestHeader
import org.springframework.web.bind.annotation.RestController

// heymoa-ai 전용 내부 조회 API — X-Internal-Token 공유 시크릿으로 호출자를 검증한다 (네트워크 차단은 추가 방어선).
@RestController
class InternalAgentContextController(
    private val internalApiAccessHandler: InternalApiAccessHandler,
    private val getInternalWorkspaceNotesService: GetInternalWorkspaceNotesService,
    private val getInternalNoteContextService: GetInternalNoteContextService,
) {
    @GetMapping("/internal/v1/workspaces/{workspaceId}/notes")
    fun workspaceNotes(
        @PathVariable @Size(min = 13, max = 13) workspaceId: String,
        @RequestHeader(name = INTERNAL_TOKEN_HEADER, required = false) internalToken: String?,
    ): ResponseEntity<AppResponse<InternalWorkspaceNotesResponse>> {
        internalApiAccessHandler.requireInternalCaller(internalToken)
        val notes = InternalWorkspaceNotesResponse.from(getInternalWorkspaceNotesService(workspaceId))
        return ResponseEntity.ok(AppResponse.success(notes))
    }

    @GetMapping("/internal/v1/notes/{noteId}/context")
    fun noteContext(
        @PathVariable @Size(min = 13, max = 13) noteId: String,
        @RequestHeader(name = INTERNAL_TOKEN_HEADER, required = false) internalToken: String?,
    ): ResponseEntity<AppResponse<InternalNoteContextResponse>> {
        internalApiAccessHandler.requireInternalCaller(internalToken)
        val context = InternalNoteContextResponse.from(getInternalNoteContextService(noteId))
        return ResponseEntity.ok(AppResponse.success(context))
    }

    companion object {
        const val INTERNAL_TOKEN_HEADER = "X-Internal-Token"
    }
}
