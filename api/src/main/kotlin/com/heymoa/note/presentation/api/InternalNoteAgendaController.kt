package com.heymoa.note.presentation.api

import com.heymoa.common.presentation.api.response.AppResponse
import com.heymoa.note.application.NoteAgendasHandler
import com.heymoa.note.application.SettleNoteAgendasService
import com.heymoa.note.presentation.api.dto.NoteAgendasResponse
import com.heymoa.note.presentation.api.dto.SettleNoteAgendasRequest
import jakarta.validation.Valid
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PutMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RestController

@RestController
class InternalNoteAgendaController(
    private val agendas: NoteAgendasHandler,
    private val settle: SettleNoteAgendasService,
) {
    @GetMapping("/internal/v1/notes/{noteId}/agendas", params = ["!turnId"])
    fun get(@PathVariable noteId: String): ResponseEntity<AppResponse<NoteAgendasResponse>> {
        val result = agendas.read(noteId)
        return ResponseEntity.ok(AppResponse.success(NoteAgendasResponse.from(result)))
    }

    @PutMapping("/internal/v1/notes/{noteId}/agendas")
    fun settle(
        @PathVariable noteId: String,
        @Valid @RequestBody request: SettleNoteAgendasRequest,
    ): ResponseEntity<AppResponse<NoteAgendasResponse>> {
        val result = settle(noteId, request.toDrafts(), request.asOfSequence)
        return ResponseEntity.ok(AppResponse.success(NoteAgendasResponse.from(result)))
    }
}
