package com.heymoa.workspace.application

import com.heymoa.shared.application.exception.RecordingInProgressException
import com.heymoa.workspace.application.event.WorkspaceMembershipEndedEvent
import com.heymoa.workspace.application.exception.WorkspaceNameMismatchException
import com.heymoa.workspace.application.exception.WorkspaceNotFoundException
import org.slf4j.LoggerFactory
import org.springframework.context.ApplicationEventPublisher
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

@Service
class LeaveWorkspaceService(
    private val workspaceMemberChangeHandler: WorkspaceMemberChangeHandler,
    private val workspaceMemberRepository: WorkspaceMemberRepository,
    private val store: WorkspaceDeletionStorePort,
    private val eventPublisher: ApplicationEventPublisher,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    @Transactional
    operator fun invoke(workspaceId: String, userId: String, workspaceName: String) {
        val workspace = workspaceMemberChangeHandler.lock(workspaceId)
        val member = workspaceMemberRepository.findByWorkspaceIdAndUserId(workspaceId, userId)
            ?: throw WorkspaceNotFoundException()
        if (workspaceName.trim() != workspace.name) throw WorkspaceNameMismatchException()

        workspaceMemberChangeHandler.requireAdminRemains(member)
        workspaceMemberRepository.delete(member)
        workspaceMemberRepository.flush()
        if (store.hasOpenRecordingBy(userId, workspaceId)) throw RecordingInProgressException()
        eventPublisher.publishEvent(
            WorkspaceMembershipEndedEvent(workspaceId, userId, WorkspaceMembershipEndedEvent.Cause.LEAVE),
        )
        log.info("워크스페이스 나가기 완료: workspaceId={}, userId={}", workspaceId, userId)
    }
}
