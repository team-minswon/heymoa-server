package com.heymoa.project.application

import com.heymoa.project.domain.Project
import com.heymoa.shared.application.event.WorkspaceCreatedEvent
import org.slf4j.LoggerFactory
import org.springframework.context.event.EventListener
import org.springframework.stereotype.Component

/**
 * 새 워크스페이스에 기본 프로젝트(「일반」)를 만든다. 회의는 프로젝트 안에만 생겨서, 없으면 첫 사용자가 프로젝트부터 만들어야 했다.
 *
 * **동기 리스너다** — 워크스페이스를 저장한 트랜잭션 안에서 돈다. 여기서 던지면 워크스페이스 생성도 롤백된다.
 * 커밋 뒤나 비동기로 바꾸지 않는다.
 */
@Component
class CreateDefaultProjectOnWorkspaceCreated(private val projectRepository: ProjectRepository) {
    private val log = LoggerFactory.getLogger(javaClass)

    @EventListener
    fun on(event: WorkspaceCreatedEvent) {
        val project = projectRepository.save(Project.create(event.workspaceId, Project.DEFAULT_NAME))
        log.info("기본 프로젝트 생성 완료: workspaceId={}, projectId={}", event.workspaceId, project.id)
    }
}
