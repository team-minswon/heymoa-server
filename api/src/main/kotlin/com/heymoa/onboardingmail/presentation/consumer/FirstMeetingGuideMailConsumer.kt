package com.heymoa.onboardingmail.presentation.consumer

import com.heymoa.onboardingmail.application.DispatchOnboardingMailsService
import com.heymoa.onboardingmail.application.SendOnboardingMailCommand
import com.heymoa.onboardingmail.application.SendOnboardingMailService
import com.heymoa.onboardingmail.domain.OnboardingMailOutboxEvent
import com.heymoa.outbox.application.Destination
import com.heymoa.outbox.application.MessageConsumer
import com.heymoa.outbox.application.OutboxMessage
import org.springframework.stereotype.Component
import java.time.Instant

@Component
class FirstMeetingGuideMailConsumer(private val send: SendOnboardingMailService) : MessageConsumer {
    override val destination = Destination.OUTBOUND

    override val eventType = OnboardingMailOutboxEvent.FIRST_MEETING_GUIDE_REQUESTED.name

    override fun consume(message: OutboxMessage) = send(
        SendOnboardingMailCommand(
            userId = message.aggregateId,
            queuedAt = Instant.parse(
                requireNotNull(message.payload[DispatchOnboardingMailsService.QUEUED_AT] as String?),
            ),
            eventId = message.eventId,
        ),
    )
}
