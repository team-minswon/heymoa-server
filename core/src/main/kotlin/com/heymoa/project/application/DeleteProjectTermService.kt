package com.heymoa.project.application

import com.heymoa.shared.application.exception.ProjectNotFoundException
import com.heymoa.workspace.application.WorkspaceAccessHandler
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

/** 이미 없는 용어를 지워도 성공이다. 프로젝트가 없는 것은 아니다. */
@Service
class DeleteProjectTermService(
    private val workspaceAccessHandler: WorkspaceAccessHandler,
    private val projectRepository: ProjectRepository,
    private val projectTermRepository: ProjectTermRepository,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    @Transactional
    operator fun invoke(userId: String, workspaceId: String, projectId: String, termId: String) {
        workspaceAccessHandler.requireMember(workspaceId, userId)
        projectRepository.findByIdAndWorkspaceId(projectId, workspaceId) ?: throw ProjectNotFoundException()
        projectTermRepository.deleteByIdAndProjectId(termId, projectId)
        log.info(
            "프로젝트 용어 삭제 완료: userId={}, workspaceId={}, projectId={}, termId={}",
            userId,
            workspaceId,
            projectId,
            termId,
        )
    }
}
