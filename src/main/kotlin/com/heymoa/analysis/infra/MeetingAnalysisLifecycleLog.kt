package com.heymoa.analysis.infra

import com.heymoa.common.infra.persistence.afterCommit
import com.heymoa.shared.application.MeetingAnalysisLifecycle
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Component
import java.time.Clock
import java.time.Duration
import java.time.Instant

/**
 * 회의 분석 요청의 상태 전이. 커밋 뒤에만 남기고 식별자·개수만 적는다. 본문과 사유 원문은 넣지 않는다.
 *
 * 종결 로그의 `elapsedSeconds` 는 요청 보관부터 종결 커밋까지다. 큐 대기와 ai 실행이 다 들어 있는 대기 SLI 다.
 */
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

    /** 한도를 넘긴 뒤 수락한 콜백. `sweptAsExpired` 는 스윕이 먼저 `expired_at` 을 적었는지다. */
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

    /** 1분 스윕이 이번 주기에 `expired_at` 을 새로 적은 행 수. 0 이면 부르지 않는다. */
    override fun expired(count: Int) = afterCommit { log.info("회의 분석 요청 만료 기록 완료: count={}", count) }

    private fun elapsedSeconds(requestedAt: Instant) = Duration.between(requestedAt, clock.instant()).seconds
}
