package com.heymoa.analysis.application

import com.heymoa.analysis.application.dto.MeetingAnalysisSource
import com.heymoa.shared.domain.TranscriptAnalysisRunStatus
import com.heymoa.transcription.application.TranscriptionSessionRepository
import org.springframework.stereotype.Component

@Component
class CheckMeetingAnalysisInputHandler(
    private val sessions: TranscriptionSessionRepository,
    private val sources: MeetingAnalysisSourceQueryDao,
) {
    fun pending(noteId: String): Pending? {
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

    /** 거절된 반영은 종결 순서상 뒤의 덮는 반영이 다시 덮어야 읽힌 것으로 heymoa-ai 가 받습니다(`meeting_readiness._apply_failure`). */
    private fun firstUnrecoveredRejection(runs: List<MeetingAnalysisSource.Run>): Long? {
        val ordered = runs.sortedWith(SOURCE_ORDER)
        ordered.forEachIndexed { index, run ->
            if (run.status != TranscriptAnalysisRunStatus.REJECTED_INVALID) return@forEachIndexed
            val later = ordered.subList(index + 1, ordered.size).filter { it.status in COVERING }
            firstGap(run.fromSequence, run.toSequence, later)?.let { return it }
        }
        return null
    }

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

        // heymoa-ai meeting_readiness._READ_PAIRS 와 같아야 합니다. 어긋나면 자동 분석이 조용히 멈춥니다
        private val COVERING = setOf(
            TranscriptAnalysisRunStatus.APPLIED,
            TranscriptAnalysisRunStatus.PARTIAL_RECORDED,
            TranscriptAnalysisRunStatus.REJECTED_OUTPUT,
        )
    }
}
