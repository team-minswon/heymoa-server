package com.heymoa.note.presentation.api

import com.heymoa.common.presentation.api.response.AppResponse
import com.heymoa.common.presentation.api.security.UserPrincipal
import com.heymoa.note.application.GetNoteShareMailService
import com.heymoa.note.application.SendNoteShareMailService
import com.heymoa.note.application.dto.SendNoteShareMailCommand
import com.heymoa.note.domain.NoteShareMailInclude
import com.heymoa.note.presentation.api.dto.NoteShareMailResponse
import com.heymoa.note.presentation.api.dto.NoteShareMailStatusResponse
import org.springframework.http.HttpStatus
import org.springframework.http.MediaType
import org.springframework.http.ResponseEntity
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RequestPart
import org.springframework.web.bind.annotation.RestController
import org.springframework.web.multipart.MultipartFile

@RestController
class NoteShareMailController(
    private val sendNoteShareMail: SendNoteShareMailService,
    private val getNoteShareMail: GetNoteShareMailService,
) {
    @PostMapping("/v1/notes/{noteId}/share-mails", consumes = [MediaType.MULTIPART_FORM_DATA_VALUE])
    fun sendShareMail(
        @AuthenticationPrincipal principal: UserPrincipal,
        @PathVariable noteId: String,
        @RequestPart("file") file: MultipartFile,
        @RequestParam("recipients") recipients: List<String>,
        @RequestParam("message", required = false) message: String?,
        @RequestParam("include", required = false) include: List<NoteShareMailInclude>?,
    ): ResponseEntity<AppResponse<NoteShareMailResponse>> {
        val mailId = sendNoteShareMail(
            SendNoteShareMailCommand(
                userId = principal.userId,
                noteId = noteId,
                file = file.bytes,
                recipients = recipients,
                message = message,
                includes = include.orEmpty().toSet(),
            ),
        )
        return ResponseEntity.status(HttpStatus.ACCEPTED).body(AppResponse.success(NoteShareMailResponse(mailId)))
    }

    @GetMapping("/v1/notes/{noteId}/share-mails/{mailId}")
    fun getShareMail(
        @AuthenticationPrincipal principal: UserPrincipal,
        @PathVariable noteId: String,
        @PathVariable mailId: String,
    ): ResponseEntity<AppResponse<NoteShareMailStatusResponse>> {
        val result = getNoteShareMail(principal.userId, noteId, mailId)
        return ResponseEntity.ok(AppResponse.success(NoteShareMailStatusResponse.from(result)))
    }
}
