package com.heymoa.proposal.presentation.api

import com.heymoa.common.presentation.api.response.AppResponse
import com.heymoa.common.presentation.api.security.UserPrincipal
import com.heymoa.proposal.application.GetNoteRelationsService
import com.heymoa.proposal.presentation.api.dto.NoteRelationsResponse
import org.springframework.http.ResponseEntity
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.RestController

@RestController
class NoteRelationController(private val getNoteRelationsService: GetNoteRelationsService) {
    @GetMapping("/v1/notes/{noteId}/relations")
    fun getRelations(
        @AuthenticationPrincipal principal: UserPrincipal,
        @PathVariable noteId: String,
    ): ResponseEntity<AppResponse<NoteRelationsResponse>> {
        val open = getNoteRelationsService(principal.userId, noteId)
        return ResponseEntity.ok(AppResponse.success(NoteRelationsResponse.from(open)))
    }
}
