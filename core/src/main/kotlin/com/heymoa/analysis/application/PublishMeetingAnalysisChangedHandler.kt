package com.heymoa.analysis.application

import com.heymoa.shared.application.event.MeetingAnalysisChangedEvent
import org.springframework.context.ApplicationEventPublisher
import org.springframework.stereotype.Component
import java.time.Clock

@Component
class PublishMeetingAnalysisChangedHandler(
    private val flow: ReadMeetingAnalysisFlowHandler,
    private val events: ApplicationEventPublisher,
    private val clock: Clock,
) {
    operator fun invoke(noteId: String) {
        events.publishEvent(MeetingAnalysisChangedEvent(noteId, clock.instant(), flow.flow(noteId)))
    }
}
