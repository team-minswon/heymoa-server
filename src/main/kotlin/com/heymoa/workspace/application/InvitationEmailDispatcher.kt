package com.heymoa.workspace.application

import com.heymoa.outbox.application.Destination
import com.heymoa.outbox.application.MessageProducer
import com.heymoa.outbox.application.OutboxDispatcher
import com.heymoa.outbox.application.ProduceMessageCommand
import com.heymoa.outbox.domain.OutboxEvent
import com.heymoa.workspace.domain.WorkspaceOutboxEvent
import org.springframework.stereotype.Component

/**
 * 아웃박스 행 하나를 `heymoa-outbound` 로 보낸다. 메일을 만드는 것은 [InvitationEmailConsumer] 다.
 *
 * `isRetryable` 을 덮지 않는다 -- 여기가 판정하는 것은 이제 SES 거절이 아니라 SQS 발행
 * 실패이고, SES 의 영구 실패는 재배달 상한을 넘겨 DLQ 가 든다.
 */
@Component
class InvitationEmailDispatcher(private val messageProducer: MessageProducer) : OutboxDispatcher {
    override val eventType = WorkspaceOutboxEvent.MEMBER_INVITED.name

    override fun dispatch(event: OutboxEvent) {
        messageProducer.send(ProduceMessageCommand.of(Destination.OUTBOUND, event))
    }
}
