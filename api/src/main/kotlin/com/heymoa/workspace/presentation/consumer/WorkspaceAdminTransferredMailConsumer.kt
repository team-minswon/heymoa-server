package com.heymoa.workspace.presentation.consumer

import com.heymoa.outbox.application.Destination
import com.heymoa.outbox.application.MessageConsumer
import com.heymoa.outbox.application.OutboxMessage
import com.heymoa.workspace.application.SendWorkspaceAdminTransferredMailService
import com.heymoa.workspace.domain.WorkspaceOutboxEvent
import org.springframework.stereotype.Component

@Component
class WorkspaceAdminTransferredMailConsumer(private val send: SendWorkspaceAdminTransferredMailService) :
    MessageConsumer {
    override val destination = Destination.OUTBOUND

    override val eventType = WorkspaceOutboxEvent.WORKSPACE_ADMIN_TRANSFERRED_MAIL_REQUESTED.name

    override fun consume(message: OutboxMessage) =
        send(message.aggregateId, message.payload["recipientUserId"] as String)
}
