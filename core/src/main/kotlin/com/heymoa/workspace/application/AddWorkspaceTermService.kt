package com.heymoa.workspace.application

import com.heymoa.shared.application.exception.TermLimitExceededException
import com.heymoa.workspace.application.dto.AddWorkspaceTermCommand
import com.heymoa.workspace.application.dto.AddedWorkspaceTerm
import com.heymoa.workspace.application.dto.WorkspaceTermResult
import com.heymoa.workspace.application.exception.WorkspaceNotFoundException
import com.heymoa.workspace.domain.WorkspaceTerm
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

@Service
class AddWorkspaceTermService(
    private val workspaceAccessHandler: WorkspaceAccessHandler,
    private val workspaceRepository: WorkspaceRepository,
    private val workspaceTermRepository: WorkspaceTermRepository,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    @Transactional
    operator fun invoke(command: AddWorkspaceTermCommand): AddedWorkspaceTerm {
        workspaceRepository.findByIdForUpdate(command.workspaceId) ?: throw WorkspaceNotFoundException()
        workspaceAccessHandler.requireMember(command.workspaceId, command.userId)

        val term = WorkspaceTerm.create(command.workspaceId, command.term)
        workspaceTermRepository.findByWorkspaceIdAndKey(command.workspaceId, term.key)?.let {
            return AddedWorkspaceTerm(WorkspaceTermResult.from(it), created = false)
        }
        if (workspaceTermRepository.countByWorkspaceId(command.workspaceId) >= WorkspaceTerm.MAX_COUNT) {
            throw TermLimitExceededException()
        }
        val saved = workspaceTermRepository.save(term)
        log.info(
            "워크스페이스 용어 추가 완료: userId={}, workspaceId={}, termId={}, termLength={}",
            command.userId,
            command.workspaceId,
            saved.id,
            saved.term.length,
        )
        return AddedWorkspaceTerm(WorkspaceTermResult.from(saved), created = true)
    }
}
