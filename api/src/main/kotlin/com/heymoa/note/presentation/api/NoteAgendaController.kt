package com.heymoa.note.presentation.api

import com.heymoa.common.presentation.api.response.AppResponse
import com.heymoa.common.presentation.api.security.UserPrincipal
import com.heymoa.note.application.ReadNoteAgendasService
import com.heymoa.note.presentation.api.dto.NoteAgendasResponse
import org.springframework.http.ResponseEntity
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.RestController

/** 노트 멤버가 안건 목록을 읽습니다. 안건은 회의 중 확정과 회의 뒤 분석이 쓰고, 화면에서 쓰는 경로는 없습니다. */
@RestController
class NoteAgendaController(private val readAgendas: ReadNoteAgendasService) {
    @GetMapping("/v1/notes/{noteId}/agendas")
    fun getNoteAgendas(
        @AuthenticationPrincipal principal: UserPrincipal,
        @PathVariable noteId: String,
    ): ResponseEntity<AppResponse<NoteAgendasResponse>> {
        val result = readAgendas(principal.userId, noteId)
        return ResponseEntity.ok(AppResponse.success(NoteAgendasResponse.from(result)))
    }
}
