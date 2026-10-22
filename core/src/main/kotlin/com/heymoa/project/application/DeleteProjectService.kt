package com.heymoa.project.application

import com.heymoa.note.application.NoteRepository
import com.heymoa.project.application.exception.ProjectHasNotesException
import com.heymoa.shared.application.exception.ProjectNotFoundException
import com.heymoa.workspace.application.WorkspaceAccessHandler
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

@Service
class DeleteProjectService(
    private val workspaceAccessHandler: WorkspaceAccessHandler,
    private val projectRepository: ProjectRepository,
    private val noteRepository: NoteRepository,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    @Transactional
    operator fun invoke(userId: String, workspaceId: String, projectId: String) {
        workspaceAccessHandler.requireAdmin(workspaceId, userId)
        // 노트 생성이 같은 행을 FOR SHARE 로 읽는다. 잠근 뒤에 노트를 세야 커밋 전 노트를 놓치지 않는다(APP-1389)
        val project = projectRepository.findByIdAndWorkspaceIdForUpdate(projectId, workspaceId)
            ?: throw ProjectNotFoundException()
        if (noteRepository.existsByProjectId(projectId)) {
            throw ProjectHasNotesException()
        }
        projectRepository.delete(project)
        log.info(
            "프로젝트 삭제 완료: userId={}, workspaceId={}, projectId={}",
            userId,
            workspaceId,
            projectId,
        )
    }
}
