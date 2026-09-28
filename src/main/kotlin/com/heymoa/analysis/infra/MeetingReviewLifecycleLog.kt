package com.heymoa.analysis.infra

import com.heymoa.common.infra.persistence.afterCommit
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Component

@Component
class MeetingReviewLifecycleLog {
    private val log = LoggerFactory.getLogger(javaClass)

    fun saved(noteId: String, reviewId: String, revision: Long) = afterCommit {
        log.info("회의 검토본 저장 완료: noteId={}, reviewId={}, revision={}", noteId, reviewId, revision)
    }
}
