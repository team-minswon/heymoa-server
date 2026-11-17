package com.heymoa.agentcontext.presentation.api

import com.heymoa.agentcontext.application.GetInternalTranscriptSegmentsService
import com.heymoa.agentcontext.application.GetInternalTranscriptUpdatesService
import com.heymoa.agentcontext.presentation.api.dto.InternalTranscriptSegmentsResponse
import com.heymoa.agentcontext.presentation.api.dto.InternalTranscriptUpdatesResponse
import com.heymoa.common.presentation.api.response.AppResponse
import jakarta.validation.constraints.Max
import jakarta.validation.constraints.Min
import jakarta.validation.constraints.Size
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController

@RestController
class InternalTranscriptSyncController(
    private val getInternalTranscriptUpdatesService: GetInternalTranscriptUpdatesService,
    private val getInternalTranscriptSegmentsService: GetInternalTranscriptSegmentsService,
) {
    @GetMapping("/internal/v1/notes/transcript-cursors")
    fun updates(
        @RequestParam(name = "noteId", required = false) @Size(max = MAX_FOLLOWED_NOTES) followedNoteIds: List<String>?,
    ): ResponseEntity<AppResponse<InternalTranscriptUpdatesResponse>> {
        val updates = InternalTranscriptUpdatesResponse.from(
            getInternalTranscriptUpdatesService(followedNoteIds.orEmpty()),
        )
        return ResponseEntity.ok(AppResponse.success(updates))
    }

    /** 정본입니다. discovery 의 `maxSequence` 보다 큰 `sequence` 가 함께 실려 나가는 것은 정상입니다. */
    @GetMapping("/internal/v1/notes/{noteId}/transcript")
    fun segments(
        @PathVariable noteId: String,
        @RequestParam(defaultValue = "0") @Min(0) after: Long,
        @RequestParam(defaultValue = DEFAULT_LIMIT) @Min(1) @Max(MAX_LIMIT) limit: Int,
    ): ResponseEntity<AppResponse<InternalTranscriptSegmentsResponse>> {
        val segments = InternalTranscriptSegmentsResponse.from(
            getInternalTranscriptSegmentsService(noteId, after, limit),
        )
        return ResponseEntity.ok(AppResponse.success(segments))
    }

    companion object {
        const val DEFAULT_LIMIT = "100"
        const val MAX_LIMIT = 500L

        // `noteId=` 반복 200개가 4KB 남짓이라 Tomcat 요청 헤더 상한(8KB) 안에 듭니다.
        const val MAX_FOLLOWED_NOTES = 200
    }
}
