package com.heymoa.workspace.presentation.consumer

import com.heymoa.outbox.application.Destination
import com.heymoa.outbox.application.MessageConsumer
import com.heymoa.outbox.application.OutboxMessage
import com.heymoa.workspace.application.SendWorkspaceDeletedMailService
import com.heymoa.workspace.domain.WorkspaceOutboxEvent
import org.springframework.stereotype.Component
import java.time.Instant

@Component
class WorkspaceDeletedMailConsumer(private val send: SendWorkspaceDeletedMailService) : MessageConsumer {
    override val destination = Destination.OUTBOUND

    override val eventType = WorkspaceOutboxEvent.WORKSPACE_DELETED_MAIL_REQUESTED.name

    override fun consume(message: OutboxMessage) = send(
        workspaceId = message.aggregateId,
        recipientUserId = message.payload["recipientUserId"] as String,
        workspaceName = message.payload["workspaceName"] as String,
        deletedAt = Instant.parse(message.payload["deletedAt"] as String),
    )
}
