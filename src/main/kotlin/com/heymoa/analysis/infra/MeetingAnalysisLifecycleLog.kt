package com.heymoa.analysis.infra

import org.slf4j.LoggerFactory
import org.springframework.stereotype.Component
import org.springframework.transaction.support.TransactionSynchronization
import org.springframework.transaction.support.TransactionSynchronizationManager

/** 회의 분석 요청의 상태 전이. 커밋 뒤에만 남기고 식별자·개수만 적는다. 본문과 사유 원문은 넣지 않는다. */
@Component
class MeetingAnalysisLifecycleLog {
    private val log = LoggerFactory.getLogger(javaClass)

    fun captured(requestId: String, noteId: String) = afterCommit {
        log.info("회의 분석 요청 보관 완료: analysisRequestId={}, noteId={}", requestId, noteId)
    }

    fun bound(requestId: String, noteId: String, runId: String) = afterCommit {
        log.info("회의 분석 실행 연결 완료: analysisRequestId={}, noteId={}, runId={}", requestId, noteId, runId)
    }

    fun completed(requestId: String, noteId: String, runId: String, succeeded: Int, failed: Int) = afterCommit {
        log.info(
            "회의 분석 종결 저장 완료: analysisRequestId={}, noteId={}, runId={}, succeededRegions={}, failedRegions={}",
            requestId,
            noteId,
            runId,
            succeeded,
            failed,
        )
    }

    fun rejected(requestId: String, noteId: String) = afterCommit {
        log.info("회의 분석 콜백 거절 기록 완료: analysisRequestId={}, noteId={}", requestId, noteId)
    }

    private fun afterCommit(write: () -> Unit) {
        TransactionSynchronizationManager.registerSynchronization(object : TransactionSynchronization {
            override fun afterCommit() = write()
        })
    }
}
