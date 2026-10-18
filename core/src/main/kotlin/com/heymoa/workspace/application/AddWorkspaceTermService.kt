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

/**
 * 워크스페이스 사전에 용어를 더한다. **멱등이다** — 대소문자를 무시해 같은 용어가 이미 있으면 새로 만들지 않고 그 항목을 돌려준다
 * (개수가 한도여도 마찬가지). 개수는 워크스페이스 행을 잠근 뒤 센다 — 동시에 두 요청이 한도 직전에 들어와도 한도를 못 넘는다.
 */
@Service
class AddWorkspaceTermService(
    private val workspaceAccessHandler: WorkspaceAccessHandler,
    private val workspaceRepository: WorkspaceRepository,
    private val workspaceTermRepository: WorkspaceTermRepository,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    @Transactional
    operator fun invoke(command: AddWorkspaceTermCommand): AddedWorkspaceTerm {
        // 잠근 뒤에 멤버인지 본다 — 멤버십 변경(추방)이 같은 행을 잠그므로, 추방이 끝난 사람의 요청이 잠금을 기다렸다 저장하지 못한다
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
