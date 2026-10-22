package com.heymoa.shared.application.event

import com.heymoa.shared.application.dto.MeetingAnalysisFlow
import java.time.Instant

/**
 * 회의 뒤 분석의 흐름이나 영역 진행이 바뀌었습니다. 발행한 트랜잭션 안에서 계산한 흐름을 싣고, 커밋 뒤 노트 토픽으로 나갑니다.
 * 흐름이 검토 가능이면 커밋 뒤 「검토할 결과가 준비되었습니다」 알림 요청도 만듭니다(PRO-67 I22).
 */
data class MeetingAnalysisChangedEvent(
    override val noteId: String,
    val occurredAt: Instant,
    val flow: MeetingAnalysisFlow,
) : NoteTopicEvent
