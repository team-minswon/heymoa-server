package com.heymoa.workspace.application

import com.heymoa.outbox.application.OutboxEventRepository
import com.heymoa.outbox.domain.OutboxEvent
import com.heymoa.shared.application.AgentChatPurgePort
import com.heymoa.shared.domain.AiDeletionOutboxEvent
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Component
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.TransactionDefinition
import org.springframework.transaction.support.TransactionTemplate
import java.time.Clock
import java.time.Duration

@Component
class ContinueWorkspaceDeletionHandler(
    private val notes: WorkspaceNoteDeletionPort,
    private val store: WorkspaceDeletionStorePort,
    private val chats: AgentChatPurgePort,
    private val workspaces: WorkspaceRepository,
    private val outbox: OutboxEventRepository,
    private val clock: Clock,
    transactionManager: PlatformTransactionManager,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    private val newTransaction = TransactionTemplate(transactionManager).apply {
        propagationBehavior = TransactionDefinition.PROPAGATION_REQUIRES_NEW
    }

    fun step(workspaceId: String, requestedBy: String) {
        val noteId = notes.nextNoteId(workspaceId)
        val done = if (noteId != null) {
            newTransaction.executeWithoutResult { notes.delete(noteId, requestedBy) }
            false
        } else {
            newTransaction.execute { finish(workspaceId) } == true
        }
        if (!done) outbox.save(WorkspaceDeletionHandler.step(workspaceId, requestedBy, clock.instant()))
    }

    private fun finish(workspaceId: String): Boolean {
        val workspace = workspaces.findByIdForUpdate(workspaceId) ?: return true
        if (!workspace.isDeleting) {
            log.warn("워크스페이스 삭제 건너뜀: workspaceId={}, reason=not_deleting", workspaceId)
            return true
        }
        val projectIds = store.lockProjectIds(workspaceId)
        if (store.hasNotes(workspaceId)) return false
        val chatCount = chats.deleteAllInWorkspace(workspaceId)
        store.purge(workspaceId)
        val now = clock.instant()
        projectIds.forEach { projectId ->
            outbox.save(
                OutboxEvent.of(
                    eventType = AiDeletionOutboxEvent.PROJECT_DELETED.name,
                    aggregateId = projectId,
                    payload = mapOf("projectId" to projectId, "deletedAt" to now.toString()),
                    now = now,
                ),
            )
        }
        log.info(
            "워크스페이스 삭제 완료: workspaceId={}, projectCount={}, chatCount={}, elapsedMs={}",
            workspaceId,
            projectIds.size,
            chatCount,
            workspace.deletingSince?.let { Duration.between(it, now).toMillis() },
        )
        return true
    }
}
