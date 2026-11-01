package com.heymoa.analysis.application

import com.heymoa.analysis.application.dto.MeetingAnalysisSource
import com.heymoa.shared.domain.TranscriptAnalysisRunStatus
import com.heymoa.transcription.application.TranscriptionSessionRepository
import org.springframework.stereotype.Component

/**
 * 종료된 회의의 분석 입력(요청 A 본문)이 준비됐는지 봅니다. 녹음이 봉인됐고, 도는 반영 실행이 없고, 거절된 반영은 뒤의 반영이
 * 다시 덮었고, 1번부터 종료 경계까지 발화가 반영 구간으로 덮였어야 합니다. 준비 전에 굳힌 본문은 heymoa-ai 가 분석하지 못합니다(NOT_READY·NEW_SOURCE_REQUIRED).
 *
 * 자동 요청([RequestMeetingAnalysisHandler.request]), 수동 재요청([CaptureMeetingAnalysisRequestHandler.retryable]), 흐름 상태
 * ([FlowLadder]) 가 모두 이 판정 하나를 씁니다. 셋이 갈리면 화면이 요청 버튼을 내놓는데 요청은 실패하는 틈이 생깁니다.
 */
@Component
class CheckMeetingAnalysisInputHandler(
    private val sessions: TranscriptionSessionRepository,
    private val sources: MeetingAnalysisSourceQueryDao,
) {
    /** 준비 전이면 그 사유, 준비됐으면 null. [Pending.detail] 은 덮이지 않은 첫 발화 번호처럼 사유에 딸린 값입니다. */
    fun pending(noteId: String): Pending? {
        // 종료가 스트림의 메모리 버퍼보다 먼저 커밋됐으면, 마지막 발화와 화자 분리 여부가 아직 결정되지 않았다.
        if (sessions.hasUnsealedMeetingEndedSession(noteId)) return Pending(UNSEALED_SESSION)
        val contents = sources.findByNoteId(noteId)
        if (contents.runs.any {
                it.status == TranscriptAnalysisRunStatus.IN_PROGRESS
            }
        ) {
            return Pending("RUN_IN_PROGRESS")
        }
        firstUnrecoveredRejection(contents.runs)?.let { return Pending("REJECTED_UNRECOVERED", it) }
        val boundary = contents.utterances.maxOfOrNull { it.sequence } ?: return null
        return firstGap(1, boundary, contents.runs.filter { it.status in COVERING })?.let { Pending("UNCOVERED", it) }
    }

    data class Pending(val reason: String, val detail: Long? = null)

    /**
     * 거절된 반영(REJECTED_INVALID)은 그 구간을 **종결 순서상 뒤의** 덮는 반영이 다시 덮어야 읽힌 것입니다. 시각과 무관하게 앞선
     * 반영이 같은 구간을 덮었어도 heymoa-ai 는 받아 주지 않습니다(`meeting_readiness._apply_failure`). 원본 읽기와 같은 순서로
     * 봅니다(`MeetingAnalysisSourceQueryDao`: 종결 순서 오름차순, 없는 것 먼저, 같으면 id). 덮이지 않은 첫 발화 번호를 돌려줍니다.
     */
    private fun firstUnrecoveredRejection(runs: List<MeetingAnalysisSource.Run>): Long? {
        val ordered = runs.sortedWith(SOURCE_ORDER)
        ordered.forEachIndexed { index, run ->
            if (run.status != TranscriptAnalysisRunStatus.REJECTED_INVALID) return@forEachIndexed
            val later = ordered.subList(index + 1, ordered.size).filter { it.status in COVERING }
            firstGap(run.fromSequence, run.toSequence, later)?.let { return it }
        }
        return null
    }

    /** [from]..[to] 를 [runs] 의 구간 합이 이어서 덮지 못하는 첫 번호. 다 덮였으면 null. */
    private fun firstGap(from: Long, to: Long, runs: List<MeetingAnalysisSource.Run>): Long? {
        var next = from
        for (run in runs.sortedBy { it.fromSequence }) {
            if (run.fromSequence > next) break
            next = maxOf(next, run.toSequence + 1)
        }
        return next.takeIf { it <= to }
    }

    companion object {
        const val UNSEALED_SESSION = "UNSEALED_SESSION"

        private val SOURCE_ORDER = compareBy<MeetingAnalysisSource.Run, Long?>(nullsFirst()) { it.completionOrder }
            .thenBy { it.runId }

        // heymoa-ai meeting_readiness._READ_PAIRS 와 같아야 한다. 어긋나면 자동 분석이 조용히 멈춘다.
        private val COVERING = setOf(
            TranscriptAnalysisRunStatus.APPLIED,
            TranscriptAnalysisRunStatus.PARTIAL_RECORDED,
            TranscriptAnalysisRunStatus.REJECTED_OUTPUT,
        )
    }
}
