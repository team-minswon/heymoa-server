package com.heymoa.project.application

import com.heymoa.project.application.dto.AddProjectTermCommand
import com.heymoa.project.application.dto.AddedProjectTerm
import com.heymoa.project.application.dto.ProjectTermResult
import com.heymoa.project.application.exception.TermInWorkspaceException
import com.heymoa.project.domain.ProjectTerm
import com.heymoa.shared.application.exception.ProjectNotFoundException
import com.heymoa.shared.application.exception.TermLimitExceededException
import com.heymoa.workspace.application.WorkspaceAccessHandler
import com.heymoa.workspace.application.WorkspaceTermRepository
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

/**
 * 프로젝트 사전에 용어를 더한다. **멱등이다** — 같은 용어(대소문자 무시)가 이미 있으면 그 항목을 돌려준다. 새 용어가 워크스페이스
 * 사전에 이미 있으면 저장하지 않고 거절한다(워크스페이스 용어는 모든 프로젝트 연결에 실린다). 개수는 프로젝트 행을 잠근 뒤 센다.
 */
@Service
class AddProjectTermService(
    private val workspaceAccessHandler: WorkspaceAccessHandler,
    private val projectRepository: ProjectRepository,
    private val projectTermRepository: ProjectTermRepository,
    private val workspaceTermRepository: WorkspaceTermRepository,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    @Transactional
    operator fun invoke(command: AddProjectTermCommand): AddedProjectTerm {
        workspaceAccessHandler.requireMember(command.workspaceId, command.userId)
        projectRepository.findByIdAndWorkspaceIdForUpdate(command.projectId, command.workspaceId)
            ?: throw ProjectNotFoundException()

        val term = ProjectTerm.create(command.projectId, command.term)
        val inWorkspace = workspaceTermRepository.findByWorkspaceIdAndKey(command.workspaceId, term.key) != null
        projectTermRepository.findByProjectIdAndKey(command.projectId, term.key)?.let {
            return AddedProjectTerm(ProjectTermResult.from(it, inWorkspace), created = false)
        }
        if (inWorkspace) throw TermInWorkspaceException()
        if (projectTermRepository.countByProjectId(command.projectId) >= ProjectTerm.MAX_COUNT) {
            throw TermLimitExceededException()
        }
        val saved = projectTermRepository.save(term)
        log.info(
            "프로젝트 용어 추가 완료: userId={}, workspaceId={}, projectId={}, termId={}, termLength={}",
            command.userId,
            command.workspaceId,
            command.projectId,
            saved.id,
            saved.term.length,
        )
        return AddedProjectTerm(ProjectTermResult.from(saved, inWorkspace = false), created = true)
    }
}
