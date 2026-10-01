package com.heymoa.workspace.application

import com.heymoa.workspace.application.event.WorkspaceMembershipEndedEvent
import com.heymoa.workspace.application.exception.SelfRemovalNotAllowedException
import com.heymoa.workspace.application.exception.WorkspaceMemberNotFoundException
import org.slf4j.LoggerFactory
import org.springframework.context.ApplicationEventPublisher
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

@Service
class RemoveWorkspaceMemberService(
    private val workspaceMemberChangeHandler: WorkspaceMemberChangeHandler,
    private val workspaceAccessHandler: WorkspaceAccessHandler,
    private val workspaceMemberRepository: WorkspaceMemberRepository,
    private val eventPublisher: ApplicationEventPublisher,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    @Transactional
    operator fun invoke(workspaceId: String, actorUserId: String, targetUserId: String) {
        workspaceMemberChangeHandler.lock(workspaceId)
        workspaceAccessHandler.requireAdmin(workspaceId, actorUserId)
        // 겸용을 허용하면 엔드포인트를 둘로 나눈 이유(권한 규칙 하나씩)가 흐려지고,
        // 웹이 자기 행의 추방 버튼을 잘못 그렸을 때 조용히 "나가기"로 성공해 버린다
        if (targetUserId == actorUserId) throw SelfRemovalNotAllowedException()

        val target = workspaceMemberRepository.findByWorkspaceIdAndUserId(workspaceId, targetUserId)
            ?: throw WorkspaceMemberNotFoundException()
        workspaceMemberChangeHandler.requireAdminRemains(target)
        workspaceMemberRepository.delete(target)
        eventPublisher.publishEvent(
            WorkspaceMembershipEndedEvent(workspaceId, targetUserId, WorkspaceMembershipEndedEvent.Cause.REMOVE),
        )
        log.info(
            "워크스페이스 멤버 추방 완료: workspaceId={}, actorUserId={}, targetUserId={}",
            workspaceId,
            actorUserId,
            targetUserId,
        )
    }
}
