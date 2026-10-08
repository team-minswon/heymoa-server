package com.heymoa.analysis.application

import com.heymoa.note.application.NoteDeletionGuard
import com.heymoa.note.application.exception.NoteAnalyzedException
import org.springframework.core.annotation.Order
import org.springframework.stereotype.Component

/**
 * 검토본이 있으면 막는다. 검토본 항목의 인용이 발화를 FK(ON DELETE 없음)로 붙잡아, 그대로 지우면 500 이다(APP-759).
 * 인용이 있을 때만이 아니라 검토본이 있을 때 막는 것은, 사람이 검토본에 인용을 더할 수 있어 삭제 가능 여부가 오락가락하지 않게 하려는 것이다.
 */
@Order(2)
@Component
class AnalyzedNoteDeletionGuard(private val reviews: MeetingReviewRepository) : NoteDeletionGuard {
    override fun check(noteId: String) {
        if (reviews.existsByNoteId(noteId)) throw NoteAnalyzedException()
    }
}
