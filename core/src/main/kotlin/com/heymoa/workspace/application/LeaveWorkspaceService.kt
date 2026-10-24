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
        // 비멤버에게는 워크스페이스의 존재를 숨긴다 — 기존 requireMember와 같은 규칙이다
        val member = workspaceMemberRepository.findByWorkspaceIdAndUserId(workspaceId, userId)
            ?: throw WorkspaceNotFoundException()
        // 되돌릴 수 없는 동작이라 확인으로 입력한 이름을 서버도 다시 본다(PRO-69). 앞뒤 공백만 걷고 정확히
        if (workspaceName.trim() != workspace.name) throw WorkspaceNameMismatchException()

        workspaceMemberChangeHandler.requireAdminRemains(member)
        workspaceMemberRepository.delete(member)
        // 내가 연 녹음이 이 워크스페이스에 열려 있으면 거절한다 — 탈퇴와 같은 규칙·같은 오류다(APP-1420). 멤버 행 DELETE 를 먼저 내보내
        // 진행 중이던 녹음 시작이 그 뒤에 줄 서게 하므로 그것도 보인다
        workspaceMemberRepository.flush()
        if (store.hasOpenRecordingBy(userId, workspaceId)) throw RecordingInProgressException()
        eventPublisher.publishEvent(
            WorkspaceMembershipEndedEvent(workspaceId, userId, WorkspaceMembershipEndedEvent.Cause.LEAVE),
        )
        log.info("워크스페이스 나가기 완료: workspaceId={}, userId={}", workspaceId, userId)
    }
}
