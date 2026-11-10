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

/**
 * 큐에서 받은 첫 가입 안내 메일 봉투 하나. 봉투에는 사용자 id·접수 표식만 있고 나머지는 서비스가 잠근 뒤 다시 읽는다. 서비스는 발송
 * 실패를 행에 마감하고 던지지 않는다 — 결과를 모르는 메일을 재배달로 다시 보내지 않는다.
 */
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
