package com.heymoa.analysis.infra

import com.heymoa.shared.application.MeetingAnalysisLifecycle
import com.heymoa.shared.application.afterCommit
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Component
import java.time.Clock
import java.time.Duration
import java.time.Instant

@Component
class MeetingAnalysisLifecycleLog(private val clock: Clock) : MeetingAnalysisLifecycle {
    private val log = LoggerFactory.getLogger(javaClass)

    override fun captured(requestId: String, noteId: String) = afterCommit {
        log.info("회의 분석 요청 보관 완료: analysisRequestId={}, noteId={}", requestId, noteId)
    }

    override fun completed(
        requestId: String,
        noteId: String,
        runId: String,
        succeeded: Int,
        failed: Int,
        requestedAt: Instant,
    ) = afterCommit {
        log.info(
            "회의 분석 종결 저장 완료: analysisRequestId={}, noteId={}, runId={}, " +
                "succeededRegionCount={}, failedRegionCount={}, elapsedSeconds={}",
            requestId,
            noteId,
            runId,
            succeeded,
            failed,
            elapsedSeconds(requestedAt),
        )
    }

    override fun progressed(requestId: String, noteId: String, runId: String, succeeded: Int, failed: Int) =
        afterCommit {
            log.info(
                "회의 분석 중간 저장 완료: analysisRequestId={}, noteId={}, runId={}, " +
                    "succeededRegionCount={}, failedRegionCount={}",
                requestId,
                noteId,
                runId,
                succeeded,
                failed,
            )
        }

    override fun rejected(requestId: String, noteId: String, requestedAt: Instant) = afterCommit {
        log.info(
            "회의 분석 콜백 거절 기록 완료: analysisRequestId={}, noteId={}, elapsedSeconds={}",
            requestId,
            noteId,
            elapsedSeconds(requestedAt),
        )
    }

    override fun lateCallback(requestId: String, noteId: String, sweptAsExpired: Boolean, requestedAt: Instant) =
        afterCommit {
            log.info(
                "회의 분석 늦은 콜백 기록 완료: analysisRequestId={}, noteId={}, sweptAsExpired={}, elapsedSeconds={}",
                requestId,
                noteId,
                sweptAsExpired,
                elapsedSeconds(requestedAt),
            )
        }

    override fun expired(count: Int) = afterCommit { log.error("회의 분석 요청 만료 기록 완료: count={}", count) }

    private fun elapsedSeconds(requestedAt: Instant) = Duration.between(requestedAt, clock.instant()).seconds
}
