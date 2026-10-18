package com.heymoa.workspace.application

import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

/** 이미 없는 용어를 지워도 성공이다. */
@Service
class DeleteWorkspaceTermService(
    private val workspaceAccessHandler: WorkspaceAccessHandler,
    private val workspaceTermRepository: WorkspaceTermRepository,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    @Transactional
    operator fun invoke(userId: String, workspaceId: String, termId: String) {
        workspaceAccessHandler.requireMember(workspaceId, userId)
        workspaceTermRepository.deleteByIdAndWorkspaceId(termId, workspaceId)
        log.info("워크스페이스 용어 삭제 완료: userId={}, workspaceId={}, termId={}", userId, workspaceId, termId)
    }
}
