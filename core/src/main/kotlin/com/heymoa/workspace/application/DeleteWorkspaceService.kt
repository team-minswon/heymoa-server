package com.heymoa.workspace.application

import com.heymoa.shared.application.ReauthProofPort
import com.heymoa.shared.application.afterCommit
import com.heymoa.shared.application.exception.ReauthRequiredException
import com.heymoa.shared.domain.ReauthPurpose
import com.heymoa.workspace.application.event.WorkspaceMembershipEndedEvent
import com.heymoa.workspace.application.exception.WorkspaceNameMismatchException
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

/**
 * 관리자가 워크스페이스를 지운다(PRO-69, APP-1380). 최근 재로그인 증명과 현재 이름(앞뒤 공백만 걷고 정확히)이 맞아야 한다. 확인이
 * 끝나면 상태 기계([WorkspaceDeletionHandler])가 접근을 막고 비동기 삭제를 건다. 증명은 커밋 뒤에 쓴다 — 녹음 중이라 거절되면
 * 같은 증명으로 다시 시도할 수 있다.
 */
@Service
class DeleteWorkspaceService(
    private val memberChange: WorkspaceMemberChangeHandler,
    private val access: WorkspaceAccessHandler,
    private val deletion: WorkspaceDeletionHandler,
    private val proofs: ReauthProofPort,
) {
    @Transactional
    operator fun invoke(userId: String, workspaceId: String, confirmName: String, proof: String?) {
        val workspace = memberChange.lock(workspaceId)
        access.requireAdmin(workspaceId, userId)
        if (confirmName.trim() != workspace.name) throw WorkspaceNameMismatchException()
        if (!proofs.isValid(proof, userId, ReauthPurpose.WORKSPACE_DELETION)) throw ReauthRequiredException()
        deletion.begin(workspace, userId, WorkspaceMembershipEndedEvent.Cause.WORKSPACE_DELETED)
        afterCommit { proofs.consume(requireNotNull(proof)) }
    }
}
