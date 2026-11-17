package com.heymoa.agentcontext.presentation.api

import com.heymoa.agentcontext.application.GetInternalNoteContextService
import com.heymoa.agentcontext.application.GetInternalWorkspaceNotesService
import com.heymoa.agentcontext.presentation.api.dto.InternalNoteContextResponse
import com.heymoa.agentcontext.presentation.api.dto.InternalWorkspaceNotesResponse
import com.heymoa.common.presentation.api.response.AppResponse
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.RestController

@RestController
class InternalAgentContextController(
    private val getInternalWorkspaceNotesService: GetInternalWorkspaceNotesService,
    private val getInternalNoteContextService: GetInternalNoteContextService,
) {
    @GetMapping("/internal/v1/workspaces/{workspaceId}/notes")
    fun workspaceNotes(
        @PathVariable workspaceId: String,
    ): ResponseEntity<AppResponse<InternalWorkspaceNotesResponse>> {
        val notes = InternalWorkspaceNotesResponse.from(getInternalWorkspaceNotesService(workspaceId))
        return ResponseEntity.ok(AppResponse.success(notes))
    }

    @GetMapping("/internal/v1/notes/{noteId}/context")
    fun noteContext(@PathVariable noteId: String): ResponseEntity<AppResponse<InternalNoteContextResponse>> {
        val context = InternalNoteContextResponse.from(getInternalNoteContextService(noteId))
        return ResponseEntity.ok(AppResponse.success(context))
    }
}
