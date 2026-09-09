package com.heymoa.analysis.infra

import org.slf4j.LoggerFactory
import org.springframework.stereotype.Component
import org.springframework.transaction.support.TransactionSynchronization
import org.springframework.transaction.support.TransactionSynchronizationManager

@Component
class MeetingReviewLifecycleLog {
    private val log = LoggerFactory.getLogger(javaClass)

    fun saved(noteId: String, reviewId: String, revision: Long) {
        TransactionSynchronizationManager.registerSynchronization(object : TransactionSynchronization {
            override fun afterCommit() {
                log.info("회의 검토본 저장 완료: noteId={}, reviewId={}, revision={}", noteId, reviewId, revision)
            }
        })
    }
}
