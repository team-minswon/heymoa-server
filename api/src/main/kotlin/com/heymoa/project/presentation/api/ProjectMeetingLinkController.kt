package com.heymoa.project.presentation.api

import com.heymoa.common.presentation.api.response.AppResponse
import com.heymoa.common.presentation.api.security.UserPrincipal
import com.heymoa.project.application.GetProjectMeetingLinksService
import com.heymoa.project.presentation.api.dto.ProjectMeetingLinksResponse
import org.springframework.http.ResponseEntity
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController

/** 프로젝트 멤버가 회의 간 연결을 읽습니다. */
@RestController
class ProjectMeetingLinkController(private val getLinks: GetProjectMeetingLinksService) {
    @GetMapping("/v1/projects/{projectId}/meeting-links")
    fun getProjectMeetingLinks(
        @AuthenticationPrincipal principal: UserPrincipal,
        @PathVariable projectId: String,
        @RequestParam(required = false) noteId: String?,
    ): ResponseEntity<AppResponse<ProjectMeetingLinksResponse>> {
        val links = getLinks(principal.userId, projectId, noteId)
        return ResponseEntity.ok(AppResponse.success(ProjectMeetingLinksResponse.from(links)))
    }
}
