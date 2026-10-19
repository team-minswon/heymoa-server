package com.heymoa.workspace.application

import com.heymoa.shared.domain.RejectedTerm
import com.heymoa.shared.domain.TermBatch
import com.heymoa.workspace.application.dto.AddWorkspaceTermsCommand
import com.heymoa.workspace.application.dto.AddedWorkspaceTerms
import com.heymoa.workspace.application.dto.WorkspaceTermResult
import com.heymoa.workspace.application.exception.WorkspaceNotFoundException
import com.heymoa.workspace.domain.WorkspaceTerm
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

/**
 * 워크스페이스 사전에 용어 여러 개를 한 번에 더한다. 항목 추가와 같은 규칙(멱등·대소문자 무시)을 목록에 적용하되,
 * **한도를 넘어도 요청 전체를 거절하지 않고** 들어갈 만큼 넣은 뒤 나머지를 항목별 사유로 돌려준다. 워크스페이스 행을 잠근 뒤 세므로
 * 동시에 들어와도 한도를 넘지 않는다.
 */
@Service
class AddWorkspaceTermsService(
    private val workspaceAccessHandler: WorkspaceAccessHandler,
    private val workspaceRepository: WorkspaceRepository,
    private val workspaceTermRepository: WorkspaceTermRepository,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    @Transactional
    operator fun invoke(command: AddWorkspaceTermsCommand): AddedWorkspaceTerms {
        workspaceRepository.findByIdForUpdate(command.workspaceId) ?: throw WorkspaceNotFoundException()
        workspaceAccessHandler.requireMember(command.workspaceId, command.userId)

        val stored = workspaceTermRepository.findAllByWorkspaceId(command.workspaceId).associateBy { it.key }
        val plan = TermBatch.plan(
            raw = command.terms,
            isExisting = { it in stored },
            capacity = (WorkspaceTerm.MAX_COUNT - stored.size).coerceAtLeast(0),
        )
        val added = plan.fresh.map { workspaceTermRepository.save(WorkspaceTerm.create(command.workspaceId, it)) }
        log.info(
            "워크스페이스 용어 일괄 추가 완료: userId={}, workspaceId={}, requested={}, added={}, existing={}, rejected={}",
            command.userId,
            command.workspaceId,
            command.terms.size,
            added.size,
            plan.existingKeys.size,
            plan.rejected.size,
        )
        return AddedWorkspaceTerms(
            added = added.map(WorkspaceTermResult::from),
            existing = plan.existingKeys.map { WorkspaceTermResult.from(stored.getValue(it)) },
            rejected = plan.rejected,
        )
    }
}
