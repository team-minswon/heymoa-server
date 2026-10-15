package com.heymoa.note.presentation.api

import com.heymoa.common.presentation.api.response.AppResponse
import com.heymoa.common.presentation.api.security.UserPrincipal
import com.heymoa.note.application.GetNoteShareMailService
import com.heymoa.note.application.ListNoteShareMailsService
import com.heymoa.note.application.SendNoteShareMailService
import com.heymoa.note.application.dto.SendNoteShareMailCommand
import com.heymoa.note.domain.NoteShareMailInclude
import com.heymoa.note.presentation.api.dto.NoteShareMailListResponse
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

/**
 * web 이 만든 회의록 PDF 를 받아 공유 메일로 접수합니다. 발송은 큐를 거치므로 202 로 접수만 알립니다.
 *
 * 입력 검증(PDF·크기·수신자·메시지 길이)은 서비스가 하고 실패마다 다른 코드로 거절합니다 — 화면이 어느 칸을 고칠지 갈라야
 * 해서 공통 검증 오류(`BAD_REQUEST` + `details`)로 접지 않습니다. 클라이언트가 보낸 파일 이름과 Content-Type 은 읽지 않습니다.
 *
 * 접수한 뒤의 받는 사람별 발송 결과(SES 가 받음·전달·반송…)는 보낸 사람이 조회로 봅니다. 메일 id 를 잃어도 노트별 목록으로
 * 다시 찾습니다.
 */
@RestController
class NoteShareMailController(
    private val sendNoteShareMail: SendNoteShareMailService,
    private val getNoteShareMail: GetNoteShareMailService,
    private val listNoteShareMails: ListNoteShareMailsService,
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

    @GetMapping("/v1/notes/{noteId}/share-mails")
    fun listShareMails(
        @AuthenticationPrincipal principal: UserPrincipal,
        @PathVariable noteId: String,
    ): ResponseEntity<AppResponse<NoteShareMailListResponse>> {
        val response =
            NoteShareMailListResponse(
                listNoteShareMails(principal.userId, noteId).map(NoteShareMailStatusResponse::from),
            )
        return ResponseEntity.ok(AppResponse.success(response))
    }
}
