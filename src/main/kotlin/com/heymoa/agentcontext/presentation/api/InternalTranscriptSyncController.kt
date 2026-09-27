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

// heymoa-ai 전용 내부 조회 API. 호출자 검증은 InternalTokenAuthenticationFilter가 경로 단위로 한다
// (X-Internal-Token 공유 시크릿, 네트워크 차단은 추가 방어선) — 컨트롤러는 검증을 신경 쓰지 않는다.
//
// server는 알림을 보내지 않는다. heymoa-ai가 이 둘을 폴링해서 당겨간다 (APP-451).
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

    /** 정본이다. discovery 가 말한 `maxSequence` 보다 큰 `sequence` 가 함께 실려 나가는 것은 정상이다. */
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
        // 건수 가드일 뿐이다. 발화 하나가 2,045자일 수 있어 건수로 문자 수를 못 묶는다 —
        // 실질 절단은 소비자가 문자 수로 하고 모자라면 더 당긴다.
        const val DEFAULT_LIMIT = "100"
        const val MAX_LIMIT = 500L

        // `noteId=` 반복 200개가 4KB 남짓이라 Tomcat 요청 헤더 상한(8KB) 안에 든다.
        const val MAX_FOLLOWED_NOTES = 200
    }
}
