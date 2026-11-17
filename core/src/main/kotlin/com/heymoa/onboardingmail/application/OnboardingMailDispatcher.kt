package com.heymoa.onboardingmail.application

import com.heymoa.onboardingmail.domain.OnboardingMailOutboxEvent
import com.heymoa.outbox.application.Destination
import com.heymoa.outbox.application.MessageProducer
import com.heymoa.outbox.application.OutboxDispatcher
import com.heymoa.outbox.application.ProduceMessageCommand
import com.heymoa.outbox.domain.OutboxEvent
import org.springframework.stereotype.Component

@Component
class OnboardingMailDispatcher(private val messageProducer: MessageProducer) : OutboxDispatcher {
    override val eventType = OnboardingMailOutboxEvent.FIRST_MEETING_GUIDE_REQUESTED.name

    override fun dispatch(event: OutboxEvent) {
        messageProducer.send(ProduceMessageCommand.of(Destination.OUTBOUND, event))
    }
}
