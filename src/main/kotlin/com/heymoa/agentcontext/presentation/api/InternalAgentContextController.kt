package com.heymoa.agentcontext.presentation.api

import com.heymoa.agentcontext.application.GetInternalNoteContextService
import com.heymoa.agentcontext.application.GetInternalWorkspaceNotesService
import com.heymoa.agentcontext.presentation.api.dto.InternalNoteContextResponse
import com.heymoa.agentcontext.presentation.api.dto.InternalWorkspaceNotesResponse
import com.heymoa.common.presentation.api.response.AppResponse
import jakarta.validation.constraints.Size
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.RestController

// heymoa-ai 전용 내부 조회 API. 호출자 검증은 InternalTokenAuthenticationFilter가 경로 단위로 한다
// (X-Internal-Token 공유 시크릿, 네트워크 차단은 추가 방어선) — 컨트롤러는 검증을 신경 쓰지 않는다.
@RestController
class InternalAgentContextController(
    private val getInternalWorkspaceNotesService: GetInternalWorkspaceNotesService,
    private val getInternalNoteContextService: GetInternalNoteContextService,
) {
    @GetMapping("/internal/v1/workspaces/{workspaceId}/notes")
    fun workspaceNotes(
        @PathVariable @Size(min = 13, max = 13) workspaceId: String,
    ): ResponseEntity<AppResponse<InternalWorkspaceNotesResponse>> {
        val notes = InternalWorkspaceNotesResponse.from(getInternalWorkspaceNotesService(workspaceId))
        return ResponseEntity.ok(AppResponse.success(notes))
    }

    @GetMapping("/internal/v1/notes/{noteId}/context")
    fun noteContext(
        @PathVariable @Size(min = 13, max = 13) noteId: String,
    ): ResponseEntity<AppResponse<InternalNoteContextResponse>> {
        val context = InternalNoteContextResponse.from(getInternalNoteContextService(noteId))
        return ResponseEntity.ok(AppResponse.success(context))
    }
}
