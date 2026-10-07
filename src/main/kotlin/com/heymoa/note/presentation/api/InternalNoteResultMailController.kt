package com.heymoa.note.presentation.api

import com.heymoa.agentchat.domain.AgentScopeTarget
import com.heymoa.agentchat.domain.AgentWriteOperation
import com.heymoa.agentchat.domain.AgentWriteTargetKind
import com.heymoa.agentchat.presentation.api.AgentApi
import com.heymoa.agentchat.presentation.api.ApprovedAgentWrite
import com.heymoa.agentchat.presentation.api.dto.AgentWriteResponse
import com.heymoa.common.presentation.api.response.AppResponse
import com.heymoa.note.application.SendNoteResultMailService
import com.heymoa.note.application.dto.SendNoteResultMailCommand
import com.heymoa.note.presentation.api.dto.NoteResultMailResponse
import com.heymoa.note.presentation.api.dto.SendNoteResultMailRequest
import jakarta.validation.Valid
import org.springframework.http.HttpStatus
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController

/** 앱 안 에이전트가 요청자 이름으로 회의 결과 메일을 보냅니다. 발송은 큐를 거치므로 202 로 접수만 알립니다. */
@AgentApi
@RestController
class InternalNoteResultMailController(private val sendNoteResultMail: SendNoteResultMailService) {
    @ApprovedAgentWrite(
        AgentWriteOperation.NOTE_RESULT_MAIL_SEND,
        scope = AgentScopeTarget.NOTE,
        scopeVariable = "noteId",
    )
    @PostMapping("/internal/v1/notes/{noteId}/result-mails")
    fun sendResultMail(
        @PathVariable noteId: String,
        @RequestParam approvalId: String,
        @RequestParam requestedBy: String,
        @Valid @RequestBody request: SendNoteResultMailRequest,
    ): ResponseEntity<AppResponse<AgentWriteResponse<NoteResultMailResponse>>> {
        val result = sendNoteResultMail(
            SendNoteResultMailCommand(
                requestedBy,
                noteId,
                request.audience.toAudience(),
                request.subject,
                request.body,
            ),
        )
        val response = AgentWriteResponse.of(
            NoteResultMailResponse.from(result),
            AgentWriteTargetKind.RESULT_MAIL,
            result.mailId,
        )
        return ResponseEntity.status(HttpStatus.ACCEPTED).body(AppResponse.success(response))
    }
}
