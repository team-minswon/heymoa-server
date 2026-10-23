package com.heymoa.workspace.application

import com.heymoa.outbox.application.OutboxEventRepository
import com.heymoa.outbox.domain.OutboxEvent
import com.heymoa.shared.application.UserEventHints
import com.heymoa.shared.application.exception.RecordingInProgressException
import com.heymoa.shared.domain.UserEventHint
import com.heymoa.workspace.application.event.WorkspaceMembershipEndedEvent
import com.heymoa.workspace.domain.Workspace
import com.heymoa.workspace.domain.WorkspaceOutboxEvent
import org.slf4j.LoggerFactory
import org.springframework.context.ApplicationEventPublisher
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import java.time.Clock

/**
 * 워크스페이스 삭제 상태 기계의 입구(PRO-69, APP-1380). 관리자 삭제와 탈퇴의 「삭제 선택」이 모두 여기를 지난다 — 같은 워크스페이스를
 * 두 경로가 따로 지우지 않는다. **부르는 쪽이 워크스페이스 락을 쥔 트랜잭션 안에서** 잠근 모델을 넘긴다.
 *
 * 한 트랜잭션에서 하는 일(순서가 동시성을 정한다):
 * 1. 멤버 행을 모두 지운다. 녹음 시작은 멤버 행을 `FOR SHARE` 로 읽으므로, 진행 중이던 시작은 이 DELETE 가 기다렸다가 그 뒤에
 *    본다. 이 뒤로는 모든 사용자 API 가 「멤버 아님」(404)이다 — 접근 차단이 곧 이것이다
 * 2. 열린 전사 세션이 있으면 거절한다(위 DELETE 뒤라 진행 중이던 시작의 세션도 보인다). 롤백되어 아무것도 바뀌지 않는다
 * 3. 대기 초대를 만료시키고 중지 회의 후속을 지운다(삭제 중에 메일·자동 종료가 돌지 않게)
 * 4. DELETING 으로 바꾸고 `WORKSPACE_DELETED`(한 걸음씩 지우는 아웃박스)와 멤버마다 안내 메일 아웃박스를 쓴다
 *
 * 멤버 이탈 이벤트를 멤버마다 같은 트랜잭션에 내므로 위임·연동이 그 자리에서 거둬지고, 커밋 뒤 SSE 가 그 워크스페이스를 뺀다.
 */
@Component
class WorkspaceDeletionHandler(
    private val members: WorkspaceMemberRepository,
    private val invitations: WorkspaceInvitationRepository,
    private val workspaces: WorkspaceRepository,
    private val store: WorkspaceDeletionStorePort,
    private val outbox: OutboxEventRepository,
    private val events: ApplicationEventPublisher,
    private val hints: UserEventHints,
    private val clock: Clock,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    /** 삭제를 시작했으면 true, 이미 삭제 중이었으면 false(멱등 — 늦게 온 쪽은 이미 시작된 삭제를 성공으로 본다). */
    @Transactional(propagation = Propagation.MANDATORY)
    fun begin(locked: Workspace, requestedBy: String, cause: WorkspaceMembershipEndedEvent.Cause): Boolean {
        val workspaceId = requireNotNull(locked.id)
        if (locked.isDeleting) return false
        val removed = members.findAllByWorkspaceId(workspaceId)
        removed.forEach(members::delete)
        members.flush()
        if (store.hasOpenRecording(workspaceId)) throw RecordingInProgressException()

        val now = clock.instant()
        val invitees = invitations.expirePendingByWorkspaceId(workspaceId, now)
        store.cancelPausedMeetingFollowups(workspaceId)
        locked.beginDeletion(now)
        workspaces.save(locked)
        outbox.save(step(workspaceId, requestedBy, now))
        removed.forEach { member ->
            events.publishEvent(WorkspaceMembershipEndedEvent(workspaceId, member.userId, cause))
            outbox.save(
                OutboxEvent.of(
                    eventType = WorkspaceOutboxEvent.WORKSPACE_DELETED_MAIL_REQUESTED.name,
                    aggregateId = workspaceId,
                    payload = mapOf(
                        "workspaceId" to workspaceId,
                        "recipientUserId" to member.userId,
                        // 메일이 나갈 때 워크스페이스 행은 이미 없을 수 있다. 표시할 이름만 싣는다(사용자가 지은 이름, 100자 이하)
                        "workspaceName" to locked.name,
                        "deletedAt" to now.toString(),
                    ),
                    now = now,
                ),
            )
        }
        invitees.forEach { hints.publishAfterCommit(UserEventHint.NotificationsChanged(it)) }
        log.info(
            "워크스페이스 삭제 시작 완료: workspaceId={}, userId={}, memberCount={}, cause={}",
            workspaceId,
            requestedBy,
            removed.size,
            cause.name.lowercase(),
        )
        return true
    }

    companion object {
        /** 삭제 한 걸음. 디스패처가 다음 걸음을 같은 모양으로 다시 쓴다. */
        fun step(workspaceId: String, requestedBy: String, now: java.time.Instant) = OutboxEvent.of(
            eventType = WorkspaceOutboxEvent.WORKSPACE_DELETED.name,
            aggregateId = workspaceId,
            payload = mapOf("workspaceId" to workspaceId, "requestedBy" to requestedBy),
            now = now,
        )
    }
}
