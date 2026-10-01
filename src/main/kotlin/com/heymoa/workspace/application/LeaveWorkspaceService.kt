package com.heymoa.workspace.application

import com.heymoa.workspace.application.event.WorkspaceMembershipEndedEvent
import com.heymoa.workspace.application.exception.WorkspaceNotFoundException
import org.slf4j.LoggerFactory
import org.springframework.context.ApplicationEventPublisher
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

@Service
class LeaveWorkspaceService(
    private val workspaceMemberChangeHandler: WorkspaceMemberChangeHandler,
    private val workspaceMemberRepository: WorkspaceMemberRepository,
    private val eventPublisher: ApplicationEventPublisher,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    @Transactional
    operator fun invoke(workspaceId: String, userId: String) {
        workspaceMemberChangeHandler.lock(workspaceId)
        // 비멤버에게는 워크스페이스의 존재를 숨긴다 — 기존 requireMember와 같은 규칙이다
        val member = workspaceMemberRepository.findByWorkspaceIdAndUserId(workspaceId, userId)
            ?: throw WorkspaceNotFoundException()

        workspaceMemberChangeHandler.requireAdminRemains(member)
        workspaceMemberRepository.delete(member)
        eventPublisher.publishEvent(
            WorkspaceMembershipEndedEvent(workspaceId, userId, WorkspaceMembershipEndedEvent.Cause.LEAVE),
        )
        log.info("워크스페이스 나가기 완료: workspaceId={}, userId={}", workspaceId, userId)
    }
}
