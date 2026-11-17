package com.heymoa.auth.application

import com.heymoa.outbox.application.OutboxDispatcher
import com.heymoa.outbox.domain.OutboxEvent
import com.heymoa.user.domain.UserOutboxEvent
import org.springframework.stereotype.Component

@Component
class UserDeletedDispatcher(private val purge: PurgeDeletedUserHandler) : OutboxDispatcher {
    override val eventType = UserOutboxEvent.USER_DELETED.name

    override fun dispatch(event: OutboxEvent) = purge.purge(event.aggregateId)
}
