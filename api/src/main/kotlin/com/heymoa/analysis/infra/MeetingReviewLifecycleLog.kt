package com.heymoa.analysis.infra

import com.heymoa.shared.application.MeetingReviewLifecycle
import com.heymoa.shared.application.afterCommit
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Component

@Component
class MeetingReviewLifecycleLog : MeetingReviewLifecycle {
    private val log = LoggerFactory.getLogger(javaClass)

    override fun saved(noteId: String, reviewId: String, revision: Long) = afterCommit {
        log.info("회의 검토본 저장 완료: noteId={}, reviewId={}, revision={}", noteId, reviewId, revision)
    }

    override fun enriched(noteId: String, reviewId: String, itemCount: Int, revision: Long) = afterCommit {
        log.info(
            "회의 검토본 담당·기한 반영 완료: noteId={}, reviewId={}, itemCount={}, revision={}",
            noteId,
            reviewId,
            itemCount,
            revision,
        )
    }

    override fun enrichmentSkipped(noteId: String, reviewId: String, reason: String) =
        log.info("회의 검토본 담당·기한 반영 건너뜀: noteId={}, reviewId={}, reason={}", noteId, reviewId, reason)
}
