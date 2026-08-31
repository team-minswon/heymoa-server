package com.heymoa.contextclassification.presentation.api

import com.heymoa.common.presentation.api.response.AppResponse
import com.heymoa.contextclassification.application.GetContextCandidateOperationsService
import com.heymoa.contextclassification.presentation.api.dto.ContextCandidateOperationsResponse
import com.heymoa.contextclassification.presentation.api.dto.ContextOperationCursorCodec
import jakarta.validation.constraints.Max
import jakarta.validation.constraints.Min
import jakarta.validation.constraints.Pattern
import jakarta.validation.constraints.Size
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController

// heymoa-ai 전용 후보 operation 증분 피드 (APP-497). ai 가 cycle 밖 백그라운드에서 당겨
// 자기 색인에 append 한다. 호출자 검증은 InternalTokenAuthenticationFilter 가 경로 단위로 한다.
@RestController
class InternalContextCandidateOperationController(
    private val getContextCandidateOperationsService: GetContextCandidateOperationsService,
) {
    @GetMapping("/internal/v1/notes/{noteId}/context-candidate-operations")
    fun operations(
        @PathVariable @Size(min = 13, max = 13) noteId: String,
        @RequestParam(required = false) @Pattern(regexp = ContextOperationCursorCodec.PATTERN) since: String?,
        @RequestParam(defaultValue = DEFAULT_LIMIT) @Min(1) @Max(MAX_LIMIT) limit: Int,
    ): ResponseEntity<AppResponse<ContextCandidateOperationsResponse>> {
        val operations = getContextCandidateOperationsService(
            noteId,
            since?.let(ContextOperationCursorCodec::decode),
            limit,
        )
        return ResponseEntity.ok(AppResponse.success(ContextCandidateOperationsResponse.from(operations)))
    }

    companion object {
        const val DEFAULT_LIMIT = "100"
        const val MAX_LIMIT = 500L
    }
}
