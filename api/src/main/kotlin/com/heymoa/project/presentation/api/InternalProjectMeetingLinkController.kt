package com.heymoa.project.presentation.api

import com.heymoa.common.presentation.api.response.AppResponse
import com.heymoa.project.application.ProjectMeetingLinksHandler
import com.heymoa.project.presentation.api.dto.ProjectMeetingLinksResponse
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController

/** 채팅이 프로젝트 그림을 물을 때 읽는 회의 간 연결입니다. 공개 경로와 같은 모양입니다. */
@RestController
class InternalProjectMeetingLinkController(private val links: ProjectMeetingLinksHandler) {
    @GetMapping("/internal/v1/projects/{projectId}/meeting-links")
    fun getProjectMeetingLinks(
        @PathVariable projectId: String,
        @RequestParam(required = false) noteId: String?,
    ): ResponseEntity<AppResponse<ProjectMeetingLinksResponse>> {
        val result = links.read(projectId, noteId)
        return ResponseEntity.ok(AppResponse.success(ProjectMeetingLinksResponse.from(result)))
    }
}
