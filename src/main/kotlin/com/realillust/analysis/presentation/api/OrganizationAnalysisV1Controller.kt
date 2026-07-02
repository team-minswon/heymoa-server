package com.realillust.analysis.presentation.api

import com.realillust.analysis.application.GetAnalysesForOrganizationService
import com.realillust.analysis.presentation.api.dto.AnalysisListItemResponse
import com.realillust.analysis.presentation.api.dto.GetAnalysesParams
import com.realillust.common.presentation.api.dto.PageResponse
import com.realillust.common.presentation.api.response.AppResponse
import com.realillust.common.presentation.api.security.UserPrincipal
import org.springframework.http.ResponseEntity
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.ModelAttribute
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController

@RestController
@RequestMapping("/v1/organizations/{organizationPublicId}/analyses")
class OrganizationAnalysisV1Controller(
    private val getAnalysesForOrganizationService: GetAnalysesForOrganizationService,
) {
    @GetMapping
    fun getAnalyses(
        @AuthenticationPrincipal principal: UserPrincipal,
        @PathVariable organizationPublicId: String,
        @ModelAttribute params: GetAnalysesParams,
    ): ResponseEntity<AppResponse<PageResponse<AnalysisListItemResponse>>> {
        val pageParams = params.pageParams()
        val result = getAnalysesForOrganizationService(
            userId = principal.userId,
            organizationPublicId = organizationPublicId,
            filter = params.toFilter(),
            cursor = pageParams.validatedCursor(),
            limit = pageParams.validatedLimit(),
        )
        val response = PageResponse(
            items = result.items.map(AnalysisListItemResponse::from),
            hasNext = result.hasNext,
            size = result.size,
            lastCursor = result.lastCursor,
        )

        return ResponseEntity.ok(AppResponse.success(response))
    }
}
