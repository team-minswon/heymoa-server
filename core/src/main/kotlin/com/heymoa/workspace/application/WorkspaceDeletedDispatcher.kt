package com.heymoa.workspace.application

import com.heymoa.outbox.application.OutboxDispatcher
import com.heymoa.outbox.domain.OutboxEvent
import com.heymoa.workspace.domain.WorkspaceOutboxEvent
import org.springframework.stereotype.Component

/** 워크스페이스 삭제 한 걸음. 큐로 안 나가고 이 자리에서 진행한다(PRO-69, APP-1380). */
@Component
class WorkspaceDeletedDispatcher(private val deletion: ContinueWorkspaceDeletionHandler) : OutboxDispatcher {
    override val eventType = WorkspaceOutboxEvent.WORKSPACE_DELETED.name

    override fun dispatch(event: OutboxEvent) =
        deletion.step(event.aggregateId, requireNotNull(event.payload["requestedBy"] as? String))
}
