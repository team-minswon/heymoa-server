package com.heymoa.workspace.presentation.consumer

import com.heymoa.outbox.application.Destination
import com.heymoa.outbox.application.MessageConsumer
import com.heymoa.outbox.application.OutboxMessage
import com.heymoa.workspace.application.SendWorkspaceDeletedMailService
import com.heymoa.workspace.domain.WorkspaceOutboxEvent
import org.springframework.stereotype.Component
import java.time.Instant

/** 삭제된 워크스페이스 멤버 한 사람의 안내 메일 봉투(PRO-69). 던지면 큐가 재배달하고 3번이면 DLQ 로 간다. */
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
