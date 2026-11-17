package com.heymoa.workspace.application

import com.heymoa.outbox.application.OutboxDispatcher
import com.heymoa.outbox.domain.OutboxEvent
import com.heymoa.workspace.domain.WorkspaceOutboxEvent
import org.springframework.stereotype.Component

@Component
class WorkspaceDeletedDispatcher(private val deletion: ContinueWorkspaceDeletionHandler) : OutboxDispatcher {
    override val eventType = WorkspaceOutboxEvent.WORKSPACE_DELETED.name

    override fun dispatch(event: OutboxEvent) =
        deletion.step(event.aggregateId, requireNotNull(event.payload["requestedBy"] as? String))
}
