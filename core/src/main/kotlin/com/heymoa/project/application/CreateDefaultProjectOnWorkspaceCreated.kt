package com.heymoa.project.application

import com.heymoa.project.domain.Project
import com.heymoa.shared.application.event.WorkspaceCreatedEvent
import org.slf4j.LoggerFactory
import org.springframework.context.event.EventListener
import org.springframework.stereotype.Component

@Component
class CreateDefaultProjectOnWorkspaceCreated(private val projectRepository: ProjectRepository) {
    private val log = LoggerFactory.getLogger(javaClass)

    @EventListener
    fun on(event: WorkspaceCreatedEvent) {
        val project = projectRepository.save(Project.create(event.workspaceId, Project.DEFAULT_NAME))
        log.info("기본 프로젝트 생성 완료: workspaceId={}, projectId={}", event.workspaceId, project.id)
    }
}
