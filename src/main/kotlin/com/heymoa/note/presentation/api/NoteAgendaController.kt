package com.heymoa.note.presentation.api

import com.heymoa.common.presentation.api.response.AppResponse
import com.heymoa.common.presentation.api.security.UserPrincipal
import com.heymoa.note.application.CreateNoteAgendaService
import com.heymoa.note.application.DeleteNoteAgendaService
import com.heymoa.note.application.GetNoteAgendasService
import com.heymoa.note.application.UpdateNoteAgendaService
import com.heymoa.note.presentation.api.dto.NoteAgendaListResponse
import com.heymoa.note.presentation.api.dto.NoteAgendaRequest
import com.heymoa.note.presentation.api.dto.NoteAgendaResponse
import io.hypersistence.tsid.TSID
import jakarta.validation.Valid
import org.springframework.http.HttpStatus
import org.springframework.http.ResponseEntity
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.web.bind.annotation.DeleteMapping
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.PutMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController

@RestController
@RequestMapping("/v1/notes/{noteId}/agendas")
class NoteAgendaController(
    private val getAgendas: GetNoteAgendasService,
    private val createAgenda: CreateNoteAgendaService,
    private val updateAgenda: UpdateNoteAgendaService,
    private val deleteAgenda: DeleteNoteAgendaService,
) {
    @GetMapping
    fun getNoteAgendas(
        @AuthenticationPrincipal principal: UserPrincipal,
        @PathVariable noteId: TSID,
    ): ResponseEntity<AppResponse<NoteAgendaListResponse>> {
        val agendas = getAgendas(principal.userId, noteId.toString()).map(NoteAgendaResponse::from)
        return ResponseEntity.ok(AppResponse.success(NoteAgendaListResponse(agendas)))
    }

    @PostMapping
    fun createNoteAgenda(
        @AuthenticationPrincipal principal: UserPrincipal,
        @PathVariable noteId: TSID,
        @Valid @RequestBody request: NoteAgendaRequest,
    ): ResponseEntity<AppResponse<NoteAgendaResponse>> {
        val agenda = createAgenda(principal.userId, noteId.toString(), request.content)
        return ResponseEntity.status(HttpStatus.CREATED).body(AppResponse.success(NoteAgendaResponse.from(agenda)))
    }

    @PutMapping("/{agendaId}")
    fun updateNoteAgenda(
        @AuthenticationPrincipal principal: UserPrincipal,
        @PathVariable noteId: TSID,
        @PathVariable agendaId: TSID,
        @Valid @RequestBody request: NoteAgendaRequest,
    ): ResponseEntity<AppResponse<NoteAgendaResponse>> {
        val agenda = updateAgenda(principal.userId, noteId.toString(), agendaId.toString(), request.content)
        return ResponseEntity.ok(AppResponse.success(NoteAgendaResponse.from(agenda)))
    }

    @DeleteMapping("/{agendaId}")
    fun deleteNoteAgenda(
        @AuthenticationPrincipal principal: UserPrincipal,
        @PathVariable noteId: TSID,
        @PathVariable agendaId: TSID,
    ): ResponseEntity<Void> {
        deleteAgenda(principal.userId, noteId.toString(), agendaId.toString())
        return ResponseEntity.noContent().build()
    }
}
