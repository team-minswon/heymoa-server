package com.heymoa.transcription.presentation.api

import com.heymoa.common.presentation.api.response.AppResponse
import com.heymoa.common.presentation.api.security.UserPrincipal
import com.heymoa.transcription.application.GetNoteTranscriptService
import com.heymoa.transcription.application.GetTranscriptSegmentsAfterService
import com.heymoa.transcription.presentation.api.dto.TranscriptResponse
import com.heymoa.transcription.presentation.api.dto.TranscriptSegmentListResponse
import jakarta.validation.constraints.Min
import org.springframework.http.ResponseEntity
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.validation.annotation.Validated
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController

@Validated
@RestController
class TranscriptController(
    private val getNoteTranscriptService: GetNoteTranscriptService,
    private val getSegmentsAfter: GetTranscriptSegmentsAfterService,
) {
    @GetMapping("/v1/notes/{noteId}/transcript")
    fun get(
        @AuthenticationPrincipal principal: UserPrincipal,
        @PathVariable noteId: String,
    ): ResponseEntity<AppResponse<TranscriptResponse>> {
        val transcript = getNoteTranscriptService(principal.userId, noteId)
        return ResponseEntity.ok(AppResponse.success(TranscriptResponse.from(transcript)))
    }

    /**
     * 커서 뒤에 새로 붙은 발화만. **덧붙기 전용이다** — 이미 내려간 발화의 화자 지정이 바뀌는
     * 것은 이 경로로 안 보이고, 그 수렴은 전체 조회가 맡는다.
     */
    @GetMapping("/v1/notes/{noteId}/transcript/segments")
    fun getSegments(
        @AuthenticationPrincipal principal: UserPrincipal,
        @PathVariable noteId: String,
        @RequestParam @Min(0) afterStartedAtMs: Long,
        @RequestParam @Min(0) afterSequence: Long,
    ): ResponseEntity<AppResponse<TranscriptSegmentListResponse>> {
        val segments = getSegmentsAfter(principal.userId, noteId, afterStartedAtMs, afterSequence)
        return ResponseEntity.ok(AppResponse.success(TranscriptSegmentListResponse.from(segments)))
    }
}
