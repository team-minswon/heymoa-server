package com.heymoa.workspace.application

import com.heymoa.outbox.application.Destination
import com.heymoa.outbox.application.MessageProducer
import com.heymoa.outbox.application.OutboxDispatcher
import com.heymoa.outbox.application.ProduceMessageCommand
import com.heymoa.outbox.domain.OutboxEvent
import com.heymoa.shared.domain.AiDeletionOutboxEvent
import com.heymoa.workspace.domain.WorkspaceOutboxEvent
import org.springframework.stereotype.Component

/** 워크스페이스 삭제 한 걸음. 큐로 안 나가고 이 자리에서 진행한다(PRO-69, APP-1380). */
@Component
class WorkspaceDeletedDispatcher(private val deletion: ContinueWorkspaceDeletionHandler) : OutboxDispatcher {
    override val eventType = WorkspaceOutboxEvent.WORKSPACE_DELETED.name

    override fun dispatch(event: OutboxEvent) =
        deletion.step(event.aggregateId, requireNotNull(event.payload["requestedBy"] as? String))
}

/** 삭제된 워크스페이스 멤버 안내 메일. 메일을 만드는 것은 api 모듈의 큐 소비자다. */
@Component
class WorkspaceDeletedMailDispatcher(private val producer: MessageProducer) : OutboxDispatcher {
    override val eventType = WorkspaceOutboxEvent.WORKSPACE_DELETED_MAIL_REQUESTED.name

    override fun dispatch(event: OutboxEvent) = producer.send(ProduceMessageCommand.of(Destination.OUTBOUND, event))
}

/** 관리자를 넘겨받은 사람의 안내 메일. 메일을 만드는 것은 api 모듈의 큐 소비자다. */
@Component
class WorkspaceAdminTransferredMailDispatcher(private val producer: MessageProducer) : OutboxDispatcher {
    override val eventType = WorkspaceOutboxEvent.WORKSPACE_ADMIN_TRANSFERRED_MAIL_REQUESTED.name

    override fun dispatch(event: OutboxEvent) = producer.send(ProduceMessageCommand.of(Destination.OUTBOUND, event))
}

/** 지운 프로젝트를 ai 에 알린다(docs `contracts/server-ai.md`). 워크스페이스 삭제·프로젝트 삭제가 낸다. */
@Component
class ProjectDeletedDispatcher(private val producer: MessageProducer) : OutboxDispatcher {
    override val eventType = AiDeletionOutboxEvent.PROJECT_DELETED.name

    override fun dispatch(event: OutboxEvent) = producer.send(ProduceMessageCommand.of(Destination.AI, event))
}

/** 지운 채팅을 ai 에 알린다(docs `contracts/server-ai.md`). 워크스페이스 삭제·탈퇴가 낸다. */
@Component
class ChatDeletedDispatcher(private val producer: MessageProducer) : OutboxDispatcher {
    override val eventType = AiDeletionOutboxEvent.CHAT_DELETED.name

    override fun dispatch(event: OutboxEvent) = producer.send(ProduceMessageCommand.of(Destination.AI, event))
}
