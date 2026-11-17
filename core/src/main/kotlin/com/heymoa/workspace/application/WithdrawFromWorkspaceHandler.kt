package com.heymoa.workspace.application

import com.heymoa.outbox.application.OutboxEventRepository
import com.heymoa.outbox.domain.OutboxEvent
import com.heymoa.workspace.application.dto.AccountDeletionAction
import com.heymoa.workspace.application.dto.AccountDeletionPlanItem
import com.heymoa.workspace.application.dto.WorkspaceWithdrawalDecision
import com.heymoa.workspace.application.event.WorkspaceMembershipEndedEvent
import com.heymoa.workspace.application.exception.DeletionPlanChangedException
import com.heymoa.workspace.domain.Workspace
import com.heymoa.workspace.domain.WorkspaceMemberRole
import com.heymoa.workspace.domain.WorkspaceOutboxEvent
import org.springframework.context.ApplicationEventPublisher
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import java.time.Clock

@Component
class WithdrawFromWorkspaceHandler(
    private val members: WorkspaceMemberRepository,
    private val deletion: WorkspaceDeletionHandler,
    private val outbox: OutboxEventRepository,
    private val events: ApplicationEventPublisher,
    private val clock: Clock,
) {
    @Transactional(propagation = Propagation.MANDATORY)
    fun apply(
        locked: Workspace,
        userId: String,
        current: AccountDeletionPlanItem,
        decision: WorkspaceWithdrawalDecision?,
        successorUserId: String?,
    ): AccountDeletionAction {
        val workspaceId = requireNotNull(locked.id)
        return when (current.action) {
            AccountDeletionAction.DELETE -> {
                if (decision == WorkspaceWithdrawalDecision.TRANSFER) throw DeletionPlanChangedException()
                deletion.begin(locked, userId, WorkspaceMembershipEndedEvent.Cause.WORKSPACE_DELETED)
                AccountDeletionAction.DELETE
            }

            AccountDeletionAction.LEAVE -> {
                if (decision != null) throw DeletionPlanChangedException()
                leave(workspaceId, userId)
                AccountDeletionAction.LEAVE
            }

            AccountDeletionAction.TRANSFER_OR_DELETE -> when (decision) {
                WorkspaceWithdrawalDecision.DELETE -> {
                    deletion.begin(locked, userId, WorkspaceMembershipEndedEvent.Cause.WORKSPACE_DELETED)
                    AccountDeletionAction.DELETE
                }

                WorkspaceWithdrawalDecision.TRANSFER -> {
                    if (current.successorCandidates.none { it.userId == successorUserId }) {
                        throw DeletionPlanChangedException()
                    }
                    transfer(workspaceId, requireNotNull(successorUserId))
                    leave(workspaceId, userId)
                    AccountDeletionAction.TRANSFER_OR_DELETE
                }

                null -> throw DeletionPlanChangedException()
            }
        }
    }

    private fun transfer(workspaceId: String, successorUserId: String) {
        val successor = members.findByWorkspaceIdAndUserId(workspaceId, successorUserId)
            ?: throw DeletionPlanChangedException()
        successor.changeRole(WorkspaceMemberRole.ADMIN)
        members.save(successor)
        val now = clock.instant()
        outbox.save(
            OutboxEvent.of(
                eventType = WorkspaceOutboxEvent.WORKSPACE_ADMIN_TRANSFERRED_MAIL_REQUESTED.name,
                aggregateId = workspaceId,
                payload = mapOf("workspaceId" to workspaceId, "recipientUserId" to successorUserId),
                now = now,
            ),
        )
    }

    private fun leave(workspaceId: String, userId: String) {
        val member = members.findByWorkspaceIdAndUserId(workspaceId, userId) ?: throw DeletionPlanChangedException()
        members.delete(member)
        events.publishEvent(
            WorkspaceMembershipEndedEvent(workspaceId, userId, WorkspaceMembershipEndedEvent.Cause.WITHDRAW),
        )
    }
}
