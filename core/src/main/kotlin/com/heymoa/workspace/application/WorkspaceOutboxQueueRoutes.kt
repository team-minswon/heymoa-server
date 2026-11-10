package com.heymoa.workspace.application

import com.heymoa.outbox.application.Destination
import com.heymoa.outbox.application.MessageProducer
import com.heymoa.outbox.application.OutboxQueueRoutes
import com.heymoa.shared.domain.AiDeletionOutboxEvent
import com.heymoa.workspace.domain.WorkspaceOutboxEvent
import org.springframework.stereotype.Component

/** 워크스페이스가 큐로 넘기는 아웃박스 이벤트. 메일을 만드는 것은 api 모듈의 큐 소비자다. */
@Component
class WorkspaceOutboxQueueRoutes(producer: MessageProducer) :
    OutboxQueueRoutes(
        producer,
        // 초대 메일(`InvitationEmailConsumer`)
        WorkspaceOutboxEvent.MEMBER_INVITED.name to Destination.OUTBOUND,
        // 삭제된 워크스페이스 멤버 안내 메일
        WorkspaceOutboxEvent.WORKSPACE_DELETED_MAIL_REQUESTED.name to Destination.OUTBOUND,
        // 관리자를 넘겨받은 사람의 안내 메일
        WorkspaceOutboxEvent.WORKSPACE_ADMIN_TRANSFERRED_MAIL_REQUESTED.name to Destination.OUTBOUND,
        // 지운 프로젝트를 ai 에 알린다(docs `contracts/server-ai.md`). 워크스페이스 삭제·프로젝트 삭제가 낸다
        AiDeletionOutboxEvent.PROJECT_DELETED.name to Destination.AI,
        // 지운 채팅을 ai 에 알린다(docs `contracts/server-ai.md`). 워크스페이스 삭제·탈퇴가 낸다
        AiDeletionOutboxEvent.CHAT_DELETED.name to Destination.AI,
    )
