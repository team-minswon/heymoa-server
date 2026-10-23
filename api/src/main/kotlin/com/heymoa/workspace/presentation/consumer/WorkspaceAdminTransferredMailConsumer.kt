package com.heymoa.workspace.presentation.consumer

import com.heymoa.outbox.application.Destination
import com.heymoa.outbox.application.MessageConsumer
import com.heymoa.outbox.application.OutboxMessage
import com.heymoa.workspace.application.SendWorkspaceAdminTransferredMailService
import com.heymoa.workspace.domain.WorkspaceOutboxEvent
import org.springframework.stereotype.Component

/** 관리자를 넘겨받은 사람의 안내 메일 봉투(PRO-69). 던지면 큐가 재배달하고 3번이면 DLQ 로 간다. */
@Component
class WorkspaceAdminTransferredMailConsumer(private val send: SendWorkspaceAdminTransferredMailService) :
    MessageConsumer {
    override val destination = Destination.OUTBOUND

    override val eventType = WorkspaceOutboxEvent.WORKSPACE_ADMIN_TRANSFERRED_MAIL_REQUESTED.name

    override fun consume(message: OutboxMessage) =
        send(message.aggregateId, message.payload["recipientUserId"] as String)
}
