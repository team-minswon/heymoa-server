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

/** ai 확정 일꾼이 안건 목록의 출발점을 읽고, 회의 중 확정으로 통째로 바꿉니다. */
@RestController
class InternalNoteAgendaController(
    private val agendas: NoteAgendasHandler,
    private val settle: SettleNoteAgendasService,
) {
    /**
     * 채팅 에이전트의 안건 읽기 도구(`InternalNoteAgentController.getNoteAgendas`)가 같은 경로를 `turnId` 와 함께 부른다.
     * 그 도구가 server ② 에서 정리될 때까지 `turnId` 가 없는 호출만 여기로 온다.
     */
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
