package com.heymoa.workspace.application

import com.heymoa.outbox.application.Destination
import com.heymoa.outbox.application.MessageProducer
import com.heymoa.outbox.application.OutboxDispatcher
import com.heymoa.outbox.application.ProduceMessageCommand
import com.heymoa.outbox.domain.OutboxEvent
import com.heymoa.workspace.domain.WorkspaceOutboxEvent
import org.springframework.stereotype.Component

/** 아웃박스 행 하나를 큐로 보낸다. 메일을 만드는 것은 [InvitationEmailConsumer] 다. */
@Component
class InvitationEmailDispatcher(private val messageProducer: MessageProducer) : OutboxDispatcher {
    override val eventType = WorkspaceOutboxEvent.MEMBER_INVITED.name

    override fun dispatch(event: OutboxEvent) {
        messageProducer.send(ProduceMessageCommand.of(Destination.OUTBOUND, event))
    }
}
