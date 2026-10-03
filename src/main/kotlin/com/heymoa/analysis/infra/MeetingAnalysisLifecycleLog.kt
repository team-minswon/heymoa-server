package com.heymoa.analysis.infra

import com.heymoa.common.infra.persistence.afterCommit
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
class MeetingAnalysisLifecycleLog(private val clock: Clock) {
    private val log = LoggerFactory.getLogger(javaClass)

    fun captured(requestId: String, noteId: String) = afterCommit {
        log.info("회의 분석 요청 보관 완료: analysisRequestId={}, noteId={}", requestId, noteId)
    }

    fun completed(requestId: String, noteId: String, runId: String, succeeded: Int, failed: Int, requestedAt: Instant) =
        afterCommit {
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

    fun rejected(requestId: String, noteId: String, requestedAt: Instant) = afterCommit {
        log.info(
            "회의 분석 콜백 거절 기록 완료: analysisRequestId={}, noteId={}, elapsedSeconds={}",
            requestId,
            noteId,
            elapsedSeconds(requestedAt),
        )
    }

    private fun elapsedSeconds(requestedAt: Instant) = Duration.between(requestedAt, clock.instant()).seconds
}
