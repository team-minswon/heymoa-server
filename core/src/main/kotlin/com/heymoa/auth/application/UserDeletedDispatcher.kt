package com.heymoa.auth.application

import com.heymoa.outbox.application.OutboxDispatcher
import com.heymoa.outbox.domain.OutboxEvent
import com.heymoa.user.domain.UserOutboxEvent
import org.springframework.stereotype.Component

/** 탈퇴한 사용자의 개인 데이터 정리. 큐로 안 나가고 이 자리에서 한다(PRO-69, APP-1382). */
@Component
class UserDeletedDispatcher(private val purge: PurgeDeletedUserHandler) : OutboxDispatcher {
    override val eventType = UserOutboxEvent.USER_DELETED.name

    override fun dispatch(event: OutboxEvent) = purge.purge(event.aggregateId)
}
