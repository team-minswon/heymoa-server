package com.heymoa.proposal.presentation.api

import com.heymoa.common.presentation.api.response.AppResponse
import com.heymoa.proposal.application.AppendRelationEventsService
import com.heymoa.proposal.application.GetRelationEventsService
import com.heymoa.proposal.presentation.api.dto.AppendRelationEventsRequest
import com.heymoa.proposal.presentation.api.dto.RelationAppendResultsResponse
import com.heymoa.proposal.presentation.api.dto.RelationEventsResponse
import jakarta.validation.Valid
import jakarta.validation.constraints.Max
import jakarta.validation.constraints.Min
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController

@RestController
class InternalRelationEventController(
    private val appendRelationEventsService: AppendRelationEventsService,
    private val getRelationEventsService: GetRelationEventsService,
) {
    @PostMapping("/internal/v1/notes/{noteId}/relation-events")
    fun append(
        @PathVariable noteId: String,
        @Valid @RequestBody request: AppendRelationEventsRequest,
    ): ResponseEntity<AppResponse<RelationAppendResultsResponse>> {
        val results = appendRelationEventsService(request.toCommand(noteId))
        return ResponseEntity.ok(AppResponse.success(RelationAppendResultsResponse.from(results)))
    }

    /** [since] 는 그 순번을 빼고 그 뒤부터 읽습니다. 처음 읽을 때는 0 을 줍니다. */
    @GetMapping("/internal/v1/notes/{noteId}/relation-events")
    fun list(
        @PathVariable noteId: String,
        @RequestParam(defaultValue = "0") @Min(0) since: Long,
        @RequestParam(defaultValue = DEFAULT_LIMIT) @Min(1) @Max(MAX_LIMIT) limit: Int,
    ): ResponseEntity<AppResponse<RelationEventsResponse>> {
        val page = getRelationEventsService(noteId, since, limit)
        return ResponseEntity.ok(AppResponse.success(RelationEventsResponse.from(page)))
    }

    companion object {
        const val DEFAULT_LIMIT = "100"
        const val MAX_LIMIT = 500L
    }
}
