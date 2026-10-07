package com.heymoa.analysis.application

import com.heymoa.shared.application.event.MeetingAnalysisChangedEvent
import org.springframework.context.ApplicationEventPublisher
import org.springframework.stereotype.Component
import java.time.Clock

/**
 * 요청 보관, 콜백 저장, 거절, 만료 기록으로 흐름이 바뀌었음을 알립니다. 부르는 트랜잭션 안에서 흐름을 계산해 싣고, 노트 토픽
 * 리스너가 커밋 뒤에 보냅니다. 롤백되면 나가지 않습니다. 결과 본문은 싣지 않습니다.
 */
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
