package com.heymoa.analysis.presentation.api

import com.heymoa.analysis.application.AssigneeHandler
import com.heymoa.analysis.application.ReadActionContextService
import com.heymoa.analysis.presentation.api.dto.ActionContextRequest
import com.heymoa.analysis.presentation.api.dto.ActionContextResponse
import com.heymoa.common.presentation.api.response.AppResponse
import io.hypersistence.tsid.TSID
import jakarta.validation.Valid
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.ModelAttribute
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.RestController

@RestController
class ActionContextController(private val service: ReadActionContextService, private val assignees: AssigneeHandler) {
    @GetMapping("/internal/v1/notes/{noteId}/review-items/{itemId}/action-context")
    fun read(
        @PathVariable noteId: TSID,
        @PathVariable itemId: TSID,
        @Valid @ModelAttribute request: ActionContextRequest,
    ): AppResponse<ActionContextResponse> {
        val context = service(request.toQuery(noteId, itemId))
        return AppResponse.success(
            ActionContextResponse.from(context, assignees.resolve(listOfNotNull(context.item.assignee))),
        )
    }
}
