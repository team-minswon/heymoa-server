package com.heymoa.workspace.application

import com.heymoa.outbox.application.Destination
import com.heymoa.outbox.application.MessageProducer
import com.heymoa.outbox.application.OutboxQueueRoutes
import com.heymoa.shared.domain.AiDeletionOutboxEvent
import com.heymoa.workspace.domain.WorkspaceOutboxEvent
import org.springframework.stereotype.Component

@Component
class WorkspaceOutboxQueueRoutes(producer: MessageProducer) :
    OutboxQueueRoutes(
        producer,
        WorkspaceOutboxEvent.MEMBER_INVITED.name to Destination.OUTBOUND,
        WorkspaceOutboxEvent.WORKSPACE_DELETED_MAIL_REQUESTED.name to Destination.OUTBOUND,
        WorkspaceOutboxEvent.WORKSPACE_ADMIN_TRANSFERRED_MAIL_REQUESTED.name to Destination.OUTBOUND,
        AiDeletionOutboxEvent.PROJECT_DELETED.name to Destination.AI,
        AiDeletionOutboxEvent.CHAT_DELETED.name to Destination.AI,
    )
