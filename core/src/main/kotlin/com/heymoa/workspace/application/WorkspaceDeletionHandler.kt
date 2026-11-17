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
        fun step(workspaceId: String, requestedBy: String, now: java.time.Instant) = OutboxEvent.of(
            eventType = WorkspaceOutboxEvent.WORKSPACE_DELETED.name,
            aggregateId = workspaceId,
            payload = mapOf("workspaceId" to workspaceId, "requestedBy" to requestedBy),
            now = now,
        )
    }
}
